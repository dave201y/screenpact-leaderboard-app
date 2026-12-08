# Production Deployment

The API requires a Node.js host and a Supabase project. The frontend can be deployed as static Vite output, with `/api` routed to the API service.

## Required environment

Set these values in the API service, never in the frontend bundle:

- `SUPABASE_URL`
- `SUPABASE_ANON_KEY`
- `SUPABASE_SERVICE_ROLE_KEY`
- `SESSION_SECRET` with a long random value
- `FRONTEND_ORIGIN` set to the exact HTTPS frontend origin
- `API_PORT` or the host-provided `PORT`

Do not use the example owner credentials in production. Keep `.env` out of source control.

## Database setup

Apply `server/sql/schema.sql`, then `server/sql/migrations/001_atomic_usage_sync.sql` and `server/sql/migrations/002_groups.sql` in the Supabase SQL editor. The API cannot create groups or store live usage until these objects exist.

## Health and monitoring

Poll `GET /api/health`. A healthy response includes `ok: true` and reports whether the server has loaded Supabase configuration. The API logs request status and duration, authentication/session failures, sync failures, and unhandled errors to the process logger. Forward those logs to the hosting provider's log store and alert on 5xx responses, repeated sync failures, and a missing Supabase readiness flag.

## Privacy operations

- `GET /api/privacy/export` downloads the authenticated user's account and usage data as JSON.
- `POST /api/privacy/delete` permanently deletes the authenticated account after receiving `{ "confirm": "DELETE" }`.

Both endpoints require an authenticated session and a configured Supabase service-role client.

## Android release checks

Build the debug APK locally with Java 21 and Android SDK 36. Before release, use a signed release keystore, verify Usage Access disclosure text, test WorkManager sync on a physical device, and confirm the API is reachable over HTTPS.

## Not covered by this repository

The iOS collector requires Xcode, Apple Screen Time/Family Controls entitlements, and macOS. It is not implemented by the Android or web changes in this repository.
