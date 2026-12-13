# Planner MVP

An Android planner app (Kotlin). 

## Run the app
1. Copy `PlannerMVP.apk` to an Android phone (8.0 or later).
2. Tap it and allow the install.
3. Open **Planner**.

Without a backend you can still use **⋮ > Blank planner**.

## Set up templates (Supabase)
1. Create a free project at supabase.com.
2. In **Authentication > Sign In / Providers**, turn on **Allow anonymous sign-ins**.
3. In **SQL Editor**, run `supabase/schema.sql`.
4. Then run `supabase/seed.sql`.
5. In the app, tap **⋮ > Backend** and paste the Project URL and anon (publishable) key.

Never use the `service_role` key in the app.

## What it does
- Browse, preview and download templates
- Add text, tasks, checklists, schedules, habits, images, stickers and drawings
- Move, resize, duplicate, delete, undo and redo
- Auto-save, history, calendar, reminders, save to gallery

## Build from source
Open the folder in Android Studio and press Run. These Gradle files are not yet tested.
The APK was built with `build.sh`; its first lines list what it needs.

## Tests
`tests/run.sh` checks the data model and the backend client.
`tests/rls_test.sql` checks the database access rules.

## Tested so far
- On a phone: adding a task list in a blank planner, and it stays after closing the app.
- Not yet tested on a phone: templates, Supabase connection, reminders, images, drawing, gallery save.

## Not included
Login, sync across devices, cloud image upload, multi-page planners, PDF export.
