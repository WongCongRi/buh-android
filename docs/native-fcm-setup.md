# Native push for the Android app (FCM)

The Android app fires its own reminders with exact alarms, even when it's closed. A reminder set on
another device, such as a task added on the web, only reaches the phone after the app has synced. With
native push, the buh. server delivers those reminders straight to the phone, using the same schedule,
dedup and 1-minute cron as Web Push.

How it works:
- The phone registers with `POST /api/push/subscribe` as the endpoint `native-fcm:<FCM token>`. The
  request needs a verified buh. Cloud sign-in (`Authorization: Bearer <Firebase ID token>`).
- The server stores, schedules, deduplicates and persists that endpoint exactly like a browser
  subscription. When a reminder is due, it sends a data-only FCM message through the Admin SDK instead
  of `web-push`.
- The app builds the notification itself, with **Snooze 10m** and **Done**. Those actions call
  `/api/push/snooze` and `/api/push/dismiss`, the same way the web Service Worker does.
- Duplicates: if the phone has already shown a reminder from its own alarm, the pushed copy is dropped.
  The phone checks the same `taskId:reminderId` keys the web uses.

## 1. Apply the server patch

Apply [`server-native-fcm.patch`](server-native-fcm.patch) to `server.ts` in the web project
(AI Studio). It changes about 100 lines and doesn't affect browser push:

```powershell
git apply docs/server-native-fcm.patch
```

Or make the same edits by hand:
- import `getMessaging` from `firebase-admin/messaging`;
- add `native-fcm:` endpoints to `validatePushSubscription`, plus the `sendNativeFcm` helper;
- in `processDuePushReminders` and `/api/push/send-test`, send through `sendNativeFcm` when the
  endpoint is native;
- in `/api/push/subscribe`, require a verified uid for native endpoints;
- in `getEndpointHost`, label native endpoints as `android-app` in the push logs;
- cross-device dismiss: add `notifyNativeDismiss(endpoints, exceptEndpoint, taskId, reminderId)`, which
  sends `{ type: 'dismiss', taskId, reminderId }` (1h TTL) to the account's other native endpoints. Call
  it from `/api/push/snooze` (reminderId `''` when a taskId is given) and `/api/push/dismiss`
  (`completeTask ? '' : reminderId`) before `flushPersistPushState`. The phone then removes the matching
  notification (all of a task's notifications when reminderId is empty).

`firebase-admin` is already a dependency, so no new packages are needed.

## 2. Google Cloud project `gen-lang-client-0916970084`

1. Enable **Firebase Cloud Messaging API** (the V1 API, `fcm.googleapis.com`):
   APIs & Services → Library.
2. Give the server's runtime service account permission to send messages. The least-privilege role
   is **`roles/firebasecloudmessaging.admin`** (Firebase Cloud Messaging Admin). It already has
   `roles/datastore.user` for Firestore.

## 3. Redeploy and check

Redeploy the server. On the phone, sign in to buh. Cloud, then open Settings → Notifications.
"Reminders from other devices" should read **On**. The server's push logs show
`Registered push subscription (android-app)`.

To test it, close buh. on the phone and create a task with a reminder 2 minutes out in the web app.
The phone should notify at the reminder time.

Until the patch is deployed, the server rejects the registration and the app stops retrying. Local
reminders keep working as before.
