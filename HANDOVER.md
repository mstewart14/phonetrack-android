# Handover: shared location engine and jump filter (#99)

Delete this file and `jump-filter-old-wiring.patch` before opening a pull request.

## Order of work

The issue numbers are the agreed order: #99 (engine, then jump filter), #100 (areas and alerts),
#101 (smarter uploads), #102 (the Battery Saver choice; its first part was merged in #104).

## Branches

- `feat/jump-filter`: the engine, with tests. `JumpFilter` is there with its tests, not connected.
- `wip/jump-filter-settings` (this one): the same, plus the filter's settings, texts and docs.
  The settings show but do nothing yet.

## The engine

- `LookSchedule` decides when jobs look; `LoggerService` runs one GPS and one network request.
- The fastest job on an interval sets the beat. Slower jobs look on the beat nearest to when they're
  due (the later one on a tie), and stay due on their own schedule.
- GPS on between beats (new job, motion): others join only within a tenth of their interval.
- While a "Keep GPS on" job runs, the others look exactly when due.
- Jobs waiting for motion don't set the beat; in mixed mode they do.

On `feat/jump-filter`, 324 unit tests, lint and the debug build passed. It hasn't been checked on a
phone yet, and this branch hasn't been built or tested.

## Next

1. Phone test of the engine, in the Dev app: jobs of 60 s and 90 s, the second started 10-20 s after
   the first, 15 minutes with the screen off. Expected: GPS on about once a minute, the 90 s job
   recording together with the 60 s one, GPS off after each position.
   A Dev build from another computer is signed with another key: Android refuses it over the
   installed one, and uninstalling that deletes its data.
2. Connect the filter to the engine. `jump-filter-old-wiring.patch` shows how it was connected to the
   old per-job code, and the tests for it; it won't apply as it is. To decide: one filter for the
   engine or one per job. A position with poor accuracy must not become the one others are compared with.
3. Compare the battery use with the measurements of 0.5.0.
4. Open the pull request with "Fixes #99".

## Limits of the filter

App-wide settings: on by default, 252 km/h (70 m/s) and 4 m/s². The third jump in a row is accepted.
