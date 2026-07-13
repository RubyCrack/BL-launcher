# Settings Activity Delegation Implementation Plan

1. Add characterization tests for tab cache, permission actions and nested routes.
2. Implement `SettingsTabHostController`; replace `SoftReference` maps and global tab job.
3. Implement `SettingsPermissionCoordinator`; replace three pending booleans.
4. Prevent lazy controller initialization during teardown and centralize dialog cleanup.
5. Extract section navigation into focused Appearance, Functions, System/Advanced controllers.
6. Split Health live updates/formatting and Music/Display subdomains where the extraction is
   behavior-neutral and independently testable.
7. Remove dead imports/constants/comments, run Settings tests after each block, then run the
   full unit suite, concurrency guard and `assembleDebug` before integrating into `master`.
