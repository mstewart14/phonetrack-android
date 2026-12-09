package net.eneiluj.nextcloud.phonetrack.persistence;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.eneiluj.nextcloud.phonetrack.R;
import net.eneiluj.nextcloud.phonetrack.android.activity.SyslogManagerActivity;
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob;
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation;
import net.eneiluj.nextcloud.phonetrack.model.DBSession;
import net.eneiluj.nextcloud.phonetrack.model.DBSyslog;
import net.eneiluj.nextcloud.phonetrack.model.SyncError;
import net.eneiluj.nextcloud.phonetrack.persistence.room.EnabledCount;
import net.eneiluj.nextcloud.phonetrack.persistence.room.LocationEntity;
import net.eneiluj.nextcloud.phonetrack.persistence.room.LogjobEntity;
import net.eneiluj.nextcloud.phonetrack.persistence.room.PhoneTrackDatabase;
import net.eneiluj.nextcloud.phonetrack.persistence.room.SessionEntity;
import net.eneiluj.nextcloud.phonetrack.persistence.room.SyncErrorRow;
import net.eneiluj.nextcloud.phonetrack.persistence.room.SyslogEntity;
import net.eneiluj.nextcloud.phonetrack.service.LoggerService;
import net.eneiluj.nextcloud.phonetrack.util.CorrectingLocation;
import net.eneiluj.nextcloud.phonetrack.util.ICallback;
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil;

/**
 * Adds, gets, updates and deletes log jobs, sessions, positions and system log lines, with the
 * option to trigger a session sync with the server. The data is in a Room database
 * ({@link PhoneTrackDatabase}); this class keeps the methods the rest of the app calls.
 */
public class PhoneTrackSQLiteOpenHelper {

    private static final String TAG = PhoneTrackSQLiteOpenHelper.class.getSimpleName();

    private static PhoneTrackSQLiteOpenHelper instance;

    private final PhoneTrackDatabase db;
    private final SessionServerSyncHelper serverSyncHelper;
    private final Context context;
    private final String userAgent;

    private PhoneTrackSQLiteOpenHelper(Context context, PhoneTrackDatabase db) {
        this.context = context.getApplicationContext();
        this.db = db;
        userAgent = context.getString(R.string.app_name) + "/" + SupportUtil.getAppVersionName(context);
        serverSyncHelper = SessionServerSyncHelper.getInstance(this);
    }

    public static synchronized PhoneTrackSQLiteOpenHelper getInstance(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            instance = new PhoneTrackSQLiteOpenHelper(app, PhoneTrackDatabase.Companion.build(app, PhoneTrackDatabase.NAME));
        }
        return instance;
    }

    /** For tests: a helper over the given database. */
    static PhoneTrackSQLiteOpenHelper forTesting(Context context, PhoneTrackDatabase db) {
        return new PhoneTrackSQLiteOpenHelper(context, db);
    }

    public SessionServerSyncHelper getPhonetrackServerSyncHelper() {
        return serverSyncHelper;
    }

    public Context getContext() {
        return context;
    }

    // ---- sessions

    public long addSessionAndSync(DBSession session) {
        // as before Room: name and token go in swapped (see DBSession's constructor)
        DBSession dbs = new DBSession(
                0,
                session.getName(),
                session.getToken(),
                session.getNextURL(),
                session.getPublicToken(),
                session.isFromShare(),
                session.isPublic()
        );
        long id = addSession(dbs);
        notifySessionsChanged();
        return id;
    }

    long addSession(DBSession session) {
        return db.sessions().insert(toEntity(0, session));
    }

    public void clearSessions() {
        db.sessions().deleteAll();
    }

    public DBSession getSession(long id) {
        SessionEntity e = db.sessions().get(id);
        return e == null ? null : toModel(e);
    }

    public void debugPrintFullDB() {
        List<DBSession> sessions = getSessions();
        Log.v(TAG, "Full Database (" + sessions.size() + " sessions):");
        for (DBSession session : sessions) {
            Log.v(TAG, "     " + session);
        }
        List<DBLogjob> logjobs = getLogjobs();
        Log.v(TAG, "Full Database (" + logjobs.size() + " logjobs):");
        for (DBLogjob logjob : logjobs) {
            Log.v(TAG, "     " + logjob);
        }
    }

    @NonNull
    @WorkerThread
    public Map<String, DBSession> getTokenMap() {
        Map<String, DBSession> result = new HashMap<>();
        for (DBSession s : getSessions()) {
            result.put(s.getToken(), s);
        }
        return result;
    }

    @NonNull
    @WorkerThread
    public List<DBSession> getSessions() {
        return sessionModels(db.sessions().all());
    }

    @NonNull
    @WorkerThread
    public List<DBSession> getSessionsNotShared() {
        return sessionModels(db.sessions().notShared());
    }

    @NonNull
    @WorkerThread
    public List<DBSession> getSessionsPublic() {
        return sessionModels(db.sessions().publicOnes());
    }

    /**
     * Updates a single session with data from the server
     *
     * @param id            local ID of session
     * @param remoteSession session from the server.
     * @return The number of the Rows affected.
     */
    int updateSession(long id, @NonNull DBSession remoteSession) {
        int i = db.sessions().update(toEntity(id, remoteSession));
        Log.d(TAG, "updateSession: " + remoteSession + " => " + i + " rows updated");
        return i;
    }

    void deleteSession(long id) {
        db.sessions().delete(id);
    }

    void notifySessionsChanged() {
        // update the widgets
    }

    // ---- log jobs

    /**
     * Inserts a logjob directly into the Database.
     *
     * @param logjob logjob to be added.
     */
    public long addLogjob(DBLogjob logjob) {
        return db.logjobs().insert(new LogjobEntity(
                Math.max(logjob.getId(), 0), logjob.getTitle(), logjob.getUrl(), logjob.getDeviceName(),
                logjob.getMinTime(), logjob.getMinDistance(), logjob.getMinAccuracy(),
                logjob.keepGpsOnBetweenFixes(), logjob.getPost(), logjob.getJson(), logjob.isEnabled(),
                logjob.getNbSync(), 0, 0, 0, 0, 0, null,
                logjob.getToken(), logjob.getLogin(), logjob.getPassword(),
                logjob.useSignificantMotion(), logjob.useSignificantMotionMixed(), logjob.getLocationRequestTimeout()
        ));
    }

    /**
     * Get a single logjob by ID
     *
     * @param id int - ID of the requested log job
     * @return requested log job
     */
    public DBLogjob getLogjob(long id) {
        LogjobEntity e = db.logjobs().get(id);
        return e == null ? null : toModel(e);
    }

    @NonNull
    @WorkerThread
    public List<DBLogjob> getLogjobs() {
        return logjobModels(db.logjobs().all());
    }

    /**
     * The log jobs whose title, address or device name contain the query, by title.
     */
    @NonNull
    @WorkerThread
    public List<DBLogjob> searchLogjobs(@Nullable CharSequence query, @Nullable Boolean enabled) {
        // enabled: not filtered on, as before
        if (query == null) {
            return logjobModels(db.logjobs().allByTitle());
        }
        return logjobModels(db.logjobs().search("%" + query + "%"));
    }

    /** How many log jobs are off ("0") and on ("1"). */
    @NonNull
    public Map<String, Integer> getEnabledCount() {
        Map<String, Integer> enabled = new HashMap<>();
        for (EnabledCount c : db.logjobs().enabledCounts()) {
            enabled.put(c.getEnabled() ? "1" : "0", c.getCount());
        }
        return enabled;
    }

    public void resetLogjobCurrentRun(long ljId) {
        db.runInTransaction(() -> {
            db.logjobs().setNbSync(ljId, 0);
            db.locations().startNewRun(ljId);
        });
    }

    public void toggleEnabled(@NonNull DBLogjob logjob, @Nullable ICallback callback, boolean resetStats) {
        logjob.setEnabled(!logjob.isEnabled());
        db.logjobs().setEnabled(logjob.getId(), logjob.isEnabled());
        if (resetStats && logjob.isEnabled()) {
            resetLogjobCurrentRun(logjob.getId());
        }
        if (logjob.isEnabled()) {
            long ts = System.currentTimeMillis() / 1000;
            setLastActivationSystemTimestamp(logjob.getId(), ts);
            setLastActivationGpsTimestamp(logjob.getId(), ts);
        }
    }

    public DBLogjob updateLogjobAndSync(@NonNull DBLogjob oldLogjob, @Nullable String newTitle, @Nullable String newToken,
                                        @Nullable String newUrl, @Nullable String newDevicename, boolean newPost,
                                        int newMinTime, int newMinDistance, int newMinAccuracy,
                                        boolean newKeepGpsOn, boolean newUseSignificantMotion,
                                        boolean newUseSignificantMotionMixed, int newLocationTimeout,
                                        @Nullable String newLogin, @Nullable String newPassword,
                                        boolean newJson, @Nullable ICallback callback) {
        DBLogjob newLogjob;
        if (newTitle == null) {
            newLogjob = new DBLogjob(
                    oldLogjob.getId(), oldLogjob.getTitle(), oldLogjob.getUrl(),
                    oldLogjob.getToken(), oldLogjob.getDeviceName(),
                    oldLogjob.getMinTime(), oldLogjob.getMinDistance(), oldLogjob.getMinAccuracy(),
                    oldLogjob.keepGpsOnBetweenFixes(), oldLogjob.useSignificantMotion(),
                    oldLogjob.useSignificantMotionMixed(), oldLogjob.getLocationRequestTimeout(),
                    oldLogjob.getPost(), oldLogjob.isEnabled(), oldLogjob.getNbSync(),
                    oldLogjob.getLogin(), oldLogjob.getPassword(), oldLogjob.getJson()
            );
        } else {
            newLogjob = new DBLogjob(
                    oldLogjob.getId(), newTitle, newUrl, newToken, newDevicename,
                    newMinTime, newMinDistance, newMinAccuracy, newKeepGpsOn,
                    newUseSignificantMotion, newUseSignificantMotionMixed, newLocationTimeout,
                    newPost, oldLogjob.isEnabled(), oldLogjob.getNbSync(),
                    newLogin, newPassword, newJson
            );
        }
        // only the settings change; the job's state (on/off, counts, times, errors) stays
        LogjobEntity current = db.logjobs().get(newLogjob.getId());
        int rows = 0;
        if (current != null) {
            rows = db.logjobs().update(new LogjobEntity(
                    current.getId(), newLogjob.getTitle(), newLogjob.getUrl(), newLogjob.getDeviceName(),
                    newLogjob.getMinTime(), newLogjob.getMinDistance(), newLogjob.getMinAccuracy(),
                    newLogjob.keepGpsOnBetweenFixes(), newLogjob.getPost(), newLogjob.getJson(), current.getEnabled(),
                    current.getNbSync(), current.getLastSync(), current.getLastLoc(),
                    current.getLastActivationSystem(), current.getLastActivationGps(),
                    current.getLastSyncErrorTime(), current.getLastSyncError(),
                    newLogjob.getToken(), newLogjob.getLogin(), newLogjob.getPassword(),
                    newLogjob.useSignificantMotion(), newLogjob.useSignificantMotionMixed(),
                    newLogjob.getLocationRequestTimeout()
            ));
        }
        if (rows > 0) {
            return newLogjob;
        } else {
            if (callback != null) {
                callback.onFinish();
            }
            return oldLogjob;
        }
    }

    /** Deletes a log job and its positions. */
    public void deleteLogjob(long id) {
        db.runInTransaction(() -> {
            db.locations().deleteOfLogjob(id);
            db.logjobs().delete(id);
        });
    }

    public void incNbSync(@NonNull DBLogjob logjob) {
        logjob.setNbSync(logjob.getNbSync() + 1);
        db.logjobs().setNbSync(logjob.getId(), logjob.getNbSync());
    }

    public int getNbSync(long logjobId) {
        DBLogjob lj = getLogjob(logjobId);
        return (lj == null) ? 0 : lj.getNbSync();
    }

    public int getNbTotalSync() {
        return db.logjobs().totalNbSync();
    }

    public void setLastLocTimestamp(long ljId, long ts) {
        db.logjobs().setLastLoc(ljId, ts);
    }

    public long getLastLocTimestamp(long ljId) {
        return db.logjobs().lastLoc(ljId);
    }

    public void setLastActivationSystemTimestamp(long ljId, long ts) {
        db.logjobs().setLastActivationSystem(ljId, ts);
    }

    public long getLastActivationSystemTimestamp(long ljId) {
        return db.logjobs().lastActivationSystem(ljId);
    }

    public void setLastActivationGpsTimestamp(long ljId, long ts) {
        db.logjobs().setLastActivationGps(ljId, ts);
    }

    public long getLastActivationGpsTimestamp(long ljId) {
        return db.logjobs().lastActivationGps(ljId);
    }

    public void setLastSyncTimestamp(long ljId, long ts) {
        db.logjobs().setLastSync(ljId, ts);
    }

    public long getLastSyncTimestamp(long ljId) {
        return db.logjobs().lastSync(ljId);
    }

    public void setLastSyncError(long ljId, long ts, String message) {
        db.logjobs().setLastSyncError(ljId, ts, message);
    }

    public void resetLastSyncError(long ljId) {
        setLastSyncError(ljId, 0, "");
    }

    public SyncError getLastSyncError(long ljId) {
        SyncErrorRow row = db.logjobs().lastSyncError(ljId);
        return row == null ? new SyncError(0, "") : new SyncError(row.getTime(), row.getText());
    }

    // ---- positions

    public void addLocation(long ljId, CorrectingLocation loc, double battery) {
        if (LoggerService.DEBUG) { Log.d(TAG, "[writeLocation from ljid, loc, battery]"); }
        Long sat = null;
        if ("gps".equals(loc.getProvider()) && loc.getExtras() != null) {
            int s = loc.getExtras().getInt("satellites", -1);
            if (s != -1) {
                sat = (long) s;
            }
        }
        db.locations().insert(new LocationEntity(
                0, ljId, loc.getLatitude(), loc.getLongitude(), loc.getTime() / 1000,
                loc.hasBearing() ? (double) loc.getBearing() : null,
                loc.hasAltitude() ? loc.getAltitude() : null,
                loc.hasSpeed() ? (double) loc.getSpeed() : null,
                loc.hasAccuracy() ? (double) loc.getAccuracy() : null,
                sat, userAgent, false, true, battery
        ));
        setLastLocTimestamp(ljId, loc.getTime() / 1000);
    }

    public void addLocation(DBLogjobLocation dbLoc) {
        if (LoggerService.DEBUG) { Log.d(TAG, "[writeLocation from dblocation]"); }
        db.locations().insert(new LocationEntity(
                0, dbLoc.getLogjobId(), dbLoc.getLat(), dbLoc.getLon(), dbLoc.getTimestamp(),
                dbLoc.getBearing(), dbLoc.getAltitude(), dbLoc.getSpeed(), dbLoc.getAccuracy(),
                dbLoc.getSatellites(), dbLoc.getUserAgent(), dbLoc.isSynced(), dbLoc.isCurrentRun(),
                dbLoc.getBattery()
        ));
    }

    public List<DBLogjobLocation> getLocationsOfLogjob(long ljId) {
        return locationModels(db.locations().ofLogjob(ljId));
    }

    public List<DBLogjobLocation> getLocationsToSyncOfLogjob(long ljId) {
        return locationModels(db.locations().toSync(ljId));
    }

    public List<DBLogjobLocation> getCurrentRunLocationsOfLogjob(long ljId) {
        return locationModels(db.locations().currentRun(ljId));
    }

    public DBLogjobLocation getLocation(long id) {
        LocationEntity e = db.locations().get(id);
        return e == null ? null : toModel(e);
    }

    @WorkerThread
    public int getLogjobLocationCurrentRunCount(long ljId) {
        return db.locations().currentRunCount(ljId);
    }

    @WorkerThread
    public int getLogjobLocationNotSyncedCount(long ljId) {
        return db.locations().notSyncedCount(ljId);
    }

    @WorkerThread
    public int getLocationNotSyncedCount() {
        return db.locations().notSyncedCount();
    }

    /** Marks a position sent; one from an earlier run is deleted then. */
    public void setLocationSynced(long id) {
        db.locations().setSynced(id);
    }

    public void deleteLocation(long id) {
        db.locations().delete(id);
    }

    // ---- system log

    public long addSyslog(String level, String tag, String message) {
        long timestamp = System.currentTimeMillis() / 1000;
        Intent intent = new Intent(SyslogManagerActivity.BROADCAST_NEW_SYSLOG);
        intent.putExtra(SyslogManagerActivity.BROADCAST_MESSAGE, message);
        intent.putExtra(SyslogManagerActivity.BROADCAST_TIMESTAMP, timestamp);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
        return db.syslog().insert(new SyslogEntity(0, tag, message, level, timestamp));
    }

    public List<DBSyslog> getSyslogs(@Nullable Integer tsMin, @Nullable Integer tsMax) {
        List<DBSyslog> result = new ArrayList<>();
        for (SyslogEntity e : db.syslog().between(
                tsMin == null ? Long.MIN_VALUE : tsMin, tsMax == null ? Long.MAX_VALUE : tsMax)) {
            result.add(new DBSyslog(e.getMessage(), e.getTag(), e.getLevel(), e.getTimestamp()));
        }
        return result;
    }

    public void clearSyslog() {
        Log.d(TAG, "Clear syslog");
        db.syslog().deleteAll();
    }

    // ---- between the database's rows and the app's models

    private static SessionEntity toEntity(long id, DBSession s) {
        return new SessionEntity(id, s.getName(), s.getNextURL(), s.getPublicToken(), s.isFromShare(), s.isPublic(), s.getToken());
    }

    private static DBSession toModel(SessionEntity e) {
        return new DBSession(e.getId(), e.getToken(), e.getName(), e.getNextUrl(), e.getPublicToken(), e.isFromShare(), e.isPublic());
    }

    private static List<DBSession> sessionModels(List<SessionEntity> entities) {
        List<DBSession> result = new ArrayList<>(entities.size());
        for (SessionEntity e : entities) {
            result.add(toModel(e));
        }
        return result;
    }

    private static DBLogjob toModel(LogjobEntity e) {
        return new DBLogjob(e.getId(), e.getTitle(), e.getUrl(), e.getToken(), e.getDeviceName(),
                e.getMinTime(), e.getMinDistance(), e.getMinAccuracy(), e.getKeepGpsOn(),
                e.getUseSignificantMotion(), e.getUseSignificantMotionMixed(), e.getLocationTimeout(),
                e.getPost(), e.getEnabled(), e.getNbSync(), e.getLogin(), e.getPassword(), e.getJson());
    }

    private static List<DBLogjob> logjobModels(List<LogjobEntity> entities) {
        List<DBLogjob> result = new ArrayList<>(entities.size());
        for (LogjobEntity e : entities) {
            result.add(toModel(e));
        }
        return result;
    }

    private static DBLogjobLocation toModel(LocationEntity e) {
        return new DBLogjobLocation(e.getId(), e.getLogjobId(), e.getLat(), e.getLon(), e.getTime(),
                e.getBearing(), e.getAltitude(), e.getSpeed(), e.getAccuracy(), e.getSatellites(),
                e.getBattery(), e.getUserAgent(), e.getSynced(), e.getCurrentRun());
    }

    private static List<DBLogjobLocation> locationModels(List<LocationEntity> entities) {
        List<DBLogjobLocation> result = new ArrayList<>(entities.size());
        for (LocationEntity e : entities) {
            result.add(toModel(e));
        }
        return result;
    }
}
