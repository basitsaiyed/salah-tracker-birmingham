# Salah Tracker Firebase Backend (FCM + Cloud Functions + Cloud Tasks)

Pre-configured for Firebase project **`salahtracker-ab372`** (project number **`553755089444`**), Android package **`com.basitsaiyed.salahtracker`**, and Firestore `(default)` database in **`eur3`**.

## Monthly Cost Estimate (Blaze Free Tier)
- `syncMorningTimetable` (Cloud Scheduler @ 05:00 AM UK): **30 runs/month** (2,000,000 free/month)
- `dispatchSalahAlert` + Cloud Tasks: **~300 tasks/month** (1,000,000 free tasks/month, 2,000,000 free invocations/month)
- Firestore `(default)` in `eur3` (`timetables/{yyyy-MM-dd}`): **~90 writes/month** (20,000 free/day)
- Firebase Cloud Messaging (FCM): **Always $0 / unlimited free**

Set a **$1/month Billing Budget Alert** in Google Cloud Billing as a safety guardrail.

---

## Remaining Setup Checklist

### 1. Android App Config (Already Done)
- `app/google-services.json` is installed for `salahtracker-ab372` (`com.basitsaiyed.salahtracker`).
- `google-services` Gradle plugin + `firebase-bom` + `firebase-messaging` are configured in Gradle.
- Firestore `(default)` in `eur3` (Production Mode, Scheduled Backups Disabled) matches `firestore.rules` (`allow read, write: if false;`), keeping the database locked from public clients while Cloud Functions Admin SDK writes server-side.

### 2. Enable Blaze Free Tier & APIs
In Google Cloud / Firebase Console for **`salahtracker-ab372`**:
1. Upgrade the project to **Blaze** (required for 2nd Gen Cloud Functions & outbound mosque scraping) and add a **$1 monthly budget alert**.
2. Enable required APIs:
   ```bash
   gcloud services enable \
     cloudfunctions.googleapis.com \
     cloudscheduler.googleapis.com \
     cloudtasks.googleapis.com \
     fcm.googleapis.com \
     run.googleapis.com \
     --project=salahtracker-ab372
   ```

### 3. Create the Cloud Tasks Queue & Deploy Rules + Functions
From inside `firebase-backend/`:
```bash
gcloud tasks queues create salah-alerts \
  --location=europe-west2 \
  --project=salahtracker-ab372

cd functions
npm install
npm run build
cd ..
firebase deploy --only firestore:rules,functions
```

### 4. Grant Cloud Tasks Invoker & Enqueuer Roles (Run Once After First Deploy)
```bash
gcloud run services add-iam-policy-binding dispatchsalahalert \
  --region=europe-west2 \
  --member="serviceAccount:553755089444-compute@developer.gserviceaccount.com" \
  --role="roles/run.invoker" \
  --project=salahtracker-ab372

gcloud projects add-iam-policy-binding salahtracker-ab372 \
  --member="serviceAccount:553755089444-compute@developer.gserviceaccount.com" \
  --role="roles/cloudtasks.enqueuer"
```

### 5. Trigger Today's Timetable Scrape Immediately
Instead of waiting until 05:00 AM UK tomorrow:
```bash
gcloud scheduler jobs run firebase-schedule-syncMorningTimetable-europe-west2 \
  --location=europe-west2 \
  --project=salahtracker-ab372
```
You can also verify delivery anytime from **Firebase Console → Messaging → New campaign → Send test message** using the **FCM Device Token** copied from **Settings** in the app.
