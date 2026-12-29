package net.eneiluj.nextcloud.phonetrack.service

import kotlin.math.abs
import kotlin.math.min

/**
 * Decides when jobs look for a position, so that several jobs turn GPS on about as often as the
 * fastest of them would alone.
 *
 * The fastest job that knows when it looks next sets the beat, and keeps its exact interval. Slower
 * jobs look on the beat nearest to when they're due (the later one if two are as near), so at
 * most half the fastest job's interval early or late. They stay due on their own schedule, so
 * that doesn't add up.
 *
 * All times are in milliseconds since the phone started.
 */
class LookSchedule {

    interface Job {
        val intervalMillis: Long
        /** When it should look next; null while it looks, or waits for something else. */
        val due: Long?
        /** When its current search began; null when it isn't looking. */
        val lookingSince: Long?
        /** It's certain to look when its interval is over: false while it waits for motion. */
        val setsBeat: Boolean
        /** Looks all the time: GPS is on, so the others can look exactly when they're due. */
        val looksAlways: Boolean
    }

    /** [job] should look now; its next interval counts [from] this time. */
    data class Look<J : Job>(val job: J, val from: Long)

    /** Kept while it's one of the fastest, so jobs with the same interval don't take turns. */
    private var leader: Job? = null

    private fun Job.beat(): Long? = due ?: lookingSince?.let { it + intervalMillis }

    private fun leader(jobs: Collection<Job>, now: Long): Job? {
        val able = if (jobs.any { it.looksAlways && it.lookingSince != null }) emptyList() else jobs.filter {
            // one still looking after its whole interval has no next beat until it's done
            it.setsBeat && it.intervalMillis > 0 && (it.due != null || (it.beat() ?: 0) > now)
        }
        val fastest = able.minOfOrNull { it.intervalMillis }
        val candidates = able.filter { it.intervalMillis == fastest }
        return (candidates.find { it === leader } ?: candidates.minByOrNull { it.beat()!! }).also { leader = it }
    }

    /**
     * The jobs that don't wait for the leader's beat, but look when they're due: faster ones, and
     * those due well before it. A leader that waited for motion has no beat in between.
     */
    private fun Job.onItsOwn(leader: Job?): Boolean {
        if (leader == null) return true
        if (this === leader) return false
        val due = due ?: return false
        return intervalMillis < leader.intervalMillis || due + leader.intervalMillis / 2 < leader.beat()!!
    }

    /** When to call [ready] next; null when no job waits for a time. */
    fun nextWake(jobs: Collection<Job>, now: Long): Long? {
        val leader = leader(jobs, now)
        val own = jobs.filter { it.onItsOwn(leader) }.mapNotNull { it.due }
        return (own + listOfNotNull(leader?.beat())).minOrNull()
    }

    /** The jobs that should look now. */
    fun <J : Job> ready(jobs: Collection<J>, now: Long): List<Look<J>> {
        val leader = leader(jobs, now)
        val own = jobs.filter { job -> job.onItsOwn(leader) && job.due.let { it != null && it <= now } }
        val looks = own.map { Look(it, now) }
        val leaderDue = leader?.due
        if (leader == null || leaderDue == null || leaderDue > now) {
            return if (own.isEmpty()) looks else looks + nearlyDue(jobs - own.toSet(), now)
        }
        val half = leader.intervalMillis / 2.0
        return looks + jobs.filter { !it.onItsOwn(leader) }.mapNotNull { job ->
            val due = job.due
            when {
                due == null -> null
                job === leader -> Look(job, now)
                due < now + half -> Look(job, if (now - due <= half) due else now)
                else -> null
            }
        }
    }

    /**
     * GPS comes on between beats, for a new job or because the phone moved: the jobs that are so
     * nearly due that they may as well look now, and save turning it on again.
     */
    fun <J : Job> nearlyDue(jobs: Collection<J>, now: Long): List<Look<J>> {
        // GPS is on anyway
        if (jobs.any { it.looksAlways && it.lookingSince != null }) return emptyList()
        val most = leader(jobs, now)?.let { it.intervalMillis / 2 } ?: Long.MAX_VALUE
        return jobs.mapNotNull { job ->
            val due = job.due ?: return@mapNotNull null
            val early = min(job.intervalMillis / NEARLY, most)
            if (due <= now + early) Look(job, if (abs(now - due) <= early) due else now) else null
        }
    }

    private companion object {
        /** Nearly due: within this part of the job's interval. */
        const val NEARLY = 10
    }
}
