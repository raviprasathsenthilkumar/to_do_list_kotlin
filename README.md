# Planner App

A simple Android planner app made with Kotlin and Supabase.

## Features
- Choose a ready-made template
- Add tasks, notes, schedules, habits, images and drawings
- Saves automatically
- Reminders, history and calendar

## How to run
1. Install `PlannerMVP.apk` on an Android phone (8.0 or later).
2. Open the app and pick a template.
3. Tap **Download**, then **Use template**.

## Use your own Supabase (optional)
1. Turn on anonymous sign-ins.
2. Run `supabase/schema.sql`, then `supabase/seed.sql`.
3. In the app, tap **⋮ > Backend** and enter your URL and publishable key.

## Project folders
- `app` : Android code
- `supabase` : database scripts
- `tests` : tests

## Status
Templates and auto-save work on a phone. Reminders, images, drawing and gallery save are not yet tested on a phone.
