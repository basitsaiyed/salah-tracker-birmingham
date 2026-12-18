import * as admin from "firebase-admin";
import { CloudTasksClient } from "@google-cloud/tasks";
import { logger } from "firebase-functions/v2";
import { onRequest } from "firebase-functions/v2/https";
import { onSchedule } from "firebase-functions/v2/scheduler";
import {
  addDaysIso,
  DailyTimetable,
  europeLondonToUtcMillis,
  fetchBirminghamTimetable4Tier,
  PrayerName,
  todayIsoEuropeLondon,
} from "./scraper";

admin.initializeApp();

const REGION = "europe-west2";
const QUEUE_NAME = "salah-alerts";
const TOPIC_START = "bhm_salah_start";
const TOPIC_ENDING = "bhm_salah_ending_20m";

const tasksClient = new CloudTasksClient();

interface PrayerDispatchTaskPayload {
  dateIso: string;
  prayer: PrayerName;
  alertType: "START" | "ENDING_SOON";
  start24: string;
  jamaat24: string;
  end24: string;
  endMillis: number;
  endLabel: string;
  timetable: DailyTimetable;
}

function resolveProjectId(): string {
  return (
    process.env.GCLOUD_PROJECT ||
    process.env.GOOGLE_CLOUD_PROJECT ||
    (process.env.FIREBASE_CONFIG ? JSON.parse(process.env.FIREBASE_CONFIG).projectId : "")
  );
}

function buildDispatchFunctionUrl(projectId: string): string {
  return `https://${REGION}-${projectId}.cloudfunctions.net/dispatchSalahAlert`;
}

function buildAlertDefsForDay(today: DailyTimetable, tomorrow: DailyTimetable | null): PrayerDispatchTaskPayload[] {
  const nextFajr = tomorrow?.fajrStart || today.fajrStart;
  const nextFajrDate = tomorrow?.dateIso || addDaysIso(today.dateIso, 1);

  const specs: Array<{
    prayer: PrayerName;
    start24: string;
    jamaat24: string;
    endDateIso: string;
    end24: string;
    endLabel: string;
  }> = [
    {
      prayer: "FAJR",
      start24: today.fajrStart,
      jamaat24: today.fajrJamaat,
      endDateIso: today.dateIso,
      end24: today.sunrise,
      endLabel: "Sunrise",
    },
    {
      prayer: "DHUHR",
      start24: today.dhuhrStart,
      jamaat24: today.dhuhrJamaat,
      endDateIso: today.dateIso,
      end24: today.asrStart,
      endLabel: "Asr",
    },
    {
      prayer: "ASR",
      start24: today.asrStart,
      jamaat24: today.asrJamaat,
      endDateIso: today.dateIso,
      end24: today.maghribStart,
      endLabel: "Maghrib",
    },
    {
      prayer: "MAGHRIB",
      start24: today.maghribStart,
      jamaat24: today.maghribJamaat,
      endDateIso: today.dateIso,
      end24: today.ishaStart,
      endLabel: "Isha",
    },
    {
      prayer: "ISHA",
      start24: today.ishaStart,
      jamaat24: today.ishaJamaat,
      endDateIso: nextFajrDate,
      end24: nextFajr,
      endLabel: "Fajr",
    },
  ];

  const items: PrayerDispatchTaskPayload[] = [];
  for (const s of specs) {
    const endMillis = europeLondonToUtcMillis(s.endDateIso, s.end24);
    items.push({
      dateIso: today.dateIso,
      prayer: s.prayer,
      alertType: "START",
      start24: s.start24,
      jamaat24: s.jamaat24,
      end24: s.end24,
      endMillis,
      endLabel: s.endLabel,
      timetable: today,
    });
    items.push({
      dateIso: today.dateIso,
      prayer: s.prayer,
      alertType: "ENDING_SOON",
      start24: s.start24,
      jamaat24: s.jamaat24,
      end24: s.end24,
      endMillis,
      endLabel: s.endLabel,
      timetable: today,
    });
  }
  return items;
}

async function resolveRuntimeServiceAccountEmail(projectId: string): Promise<string> {
  if (process.env.FUNCTION_IDENTITY) return process.env.FUNCTION_IDENTITY;
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 1500);
    const res = await fetch(
      "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/email",
      {
        headers: { "Metadata-Flavor": "Google" },
        signal: controller.signal,
      }
    );
    clearTimeout(timer);
    if (res.ok) {
      const email = (await res.text()).trim();
      if (email.includes("@")) return email;
    }
  } catch {
    // Fallback below when running outside GCE metadata environment
  }
  return `${projectId}@appspot.gserviceaccount.com`;
}

async function enqueueAlertsForDay(
  projectId: string,
  today: DailyTimetable,
  tomorrow: DailyTimetable | null,
  nowMs: number
): Promise<number> {
  const queuePath = tasksClient.queuePath(projectId, REGION, QUEUE_NAME);
  const dispatchUrl = buildDispatchFunctionUrl(projectId);
  const serviceAccountEmail = await resolveRuntimeServiceAccountEmail(projectId);
  const defs = buildAlertDefsForDay(today, tomorrow);

  let enqueued = 0;
  for (const payload of defs) {
    const startMillis = europeLondonToUtcMillis(payload.dateIso, payload.start24);
    const triggerAtMillis =
      payload.alertType === "ENDING_SOON" ? payload.endMillis - 20 * 60 * 1000 : startMillis;

    // Skip notifications whose window has already passed (tolerance: 60s)
    if (triggerAtMillis <= nowMs - 60_000) continue;

    // Deterministic task ID makes re-runs of syncMorningTimetable idempotent
    const taskId = `salah-${payload.dateIso}-${payload.prayer}-${payload.alertType}`.toLowerCase();
    const taskName = tasksClient.taskPath(projectId, REGION, QUEUE_NAME, taskId);

    try {
      await tasksClient.createTask({
        parent: queuePath,
        task: {
          name: taskName,
          scheduleTime: {
            seconds: Math.floor(triggerAtMillis / 1000),
          },
          httpRequest: {
            httpMethod: "POST",
            url: dispatchUrl,
            headers: {
              "Content-Type": "application/json",
            },
            body: Buffer.from(JSON.stringify(payload)).toString("base64"),
            oidcToken: {
              serviceAccountEmail,
              audience: dispatchUrl,
            },
          },
        },
      });
      enqueued += 1;
    } catch (err: unknown) {
      const code = (err as { code?: number })?.code;
      // Code 6 = ALREADY_EXISTS (expected when overlapping tomorrow -> today runs)
      if (code !== 6) {
        logger.error("Failed to enqueue Cloud Task", { taskId, err });
      }
    }
  }
  return enqueued;
}

async function runMorningSyncPipeline(): Promise<{
  todayIso: string;
  tomorrowIso: string;
  enqueuedTasks: number;
  sourceToday: string;
}> {
  const projectId = resolveProjectId();
  if (!projectId) {
    throw new Error("Unable to resolve GCP Project ID from environment.");
  }

  const nowMs = Date.now();
  const todayIso = todayIsoEuropeLondon(nowMs);
  const tomorrowIso = addDaysIso(todayIso, 1);
  const dayAfterTomorrowIso = addDaysIso(todayIso, 2);

  const [todayTimetable, tomorrowTimetable, dayAfterTimetable] = await Promise.all([
    fetchBirminghamTimetable4Tier(todayIso, todayIso),
    fetchBirminghamTimetable4Tier(tomorrowIso, todayIso),
    fetchBirminghamTimetable4Tier(dayAfterTomorrowIso, todayIso),
  ]);

  if (!todayTimetable) {
    throw new Error(`Failed to resolve Birmingham timetable for ${todayIso}`);
  }

  const db = admin.firestore();
  await db.collection("timetables").doc(todayIso).set(todayTimetable, { merge: true });
  if (tomorrowTimetable) {
    await db.collection("timetables").doc(tomorrowIso).set(tomorrowTimetable, { merge: true });
  }
  if (dayAfterTimetable) {
    await db.collection("timetables").doc(dayAfterTomorrowIso).set(dayAfterTimetable, { merge: true });
  }

  let enqueuedTasks = await enqueueAlertsForDay(projectId, todayTimetable, tomorrowTimetable, nowMs);
  // Also pre-queue tomorrow so early summer Fajr (< 05:00 AM UK) is scheduled a full day ahead.
  if (tomorrowTimetable) {
    enqueuedTasks += await enqueueAlertsForDay(projectId, tomorrowTimetable, dayAfterTimetable, nowMs);
  }

  logger.info("Morning timetable sync complete", {
    todayIso,
    tomorrowIso,
    sourceToday: todayTimetable.sourceLabel,
    enqueuedTasks,
  });

  return {
    todayIso,
    tomorrowIso,
    enqueuedTasks,
    sourceToday: todayTimetable.sourceLabel,
  };
}

/**
 * Scheduled daily at 05:00 AM Europe/London (~30 invocations/month).
 * Scrapes Birmingham Central Mosque times, stores them in Firestore, and queues
 * exact high-priority FCM Cloud Tasks for Start and 20-Min Ending notifications.
 */
export const syncMorningTimetable = onSchedule(
  {
    schedule: "0 5 * * *",
    timeZone: "Europe/London",
    region: REGION,
    memory: "256MiB",
    timeoutSeconds: 120,
  },
  async () => {
    await runMorningSyncPipeline();
  }
);

/**
 * Triggered at the exact scheduled second by Cloud Tasks to deliver a high-priority
 * data-only FCM message to the corresponding topic (bhm_salah_start / bhm_salah_ending_20m).
 * Keeps Android phones in Doze mode responsive within milliseconds.
 */
export const dispatchSalahAlert = onRequest(
  {
    region: REGION,
    memory: "256MiB",
    timeoutSeconds: 30,
    invoker: "private",
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).send("Method Not Allowed");
      return;
    }

    const payload = req.body as Partial<PrayerDispatchTaskPayload>;
    if (!payload?.dateIso || !payload.prayer || !payload.alertType || !payload.timetable) {
      res.status(400).send("Invalid task payload");
      return;
    }

    const topic = payload.alertType === "ENDING_SOON" ? TOPIC_ENDING : TOPIC_START;
    const t = payload.timetable;

    const data: Record<string, string> = {
      type: "SALAH_ALERT",
      dateIso: payload.dateIso,
      prayer: payload.prayer,
      alertType: payload.alertType,
      start24: payload.start24 || "",
      jamaat24: payload.jamaat24 || "",
      end24: payload.end24 || "",
      endMillis: String(payload.endMillis || 0),
      endLabel: payload.endLabel || "",
      sourceLabel: t.sourceLabel || "Birmingham Central Mosque (FCM)",
      fajrStart: t.fajrStart,
      fajrJamaat: t.fajrJamaat,
      sunrise: t.sunrise,
      dhuhrStart: t.dhuhrStart,
      dhuhrJamaat: t.dhuhrJamaat,
      asrStart: t.asrStart,
      asrJamaat: t.asrJamaat,
      maghribStart: t.maghribStart,
      maghribJamaat: t.maghribJamaat,
      ishaStart: t.ishaStart,
      ishaJamaat: t.ishaJamaat,
      hijriDate: t.hijriDate || "",
    };

    const messageId = await admin.messaging().send({
      topic,
      data,
      android: {
        priority: "high",
        ttl: 600_000, // 10 minutes max TTL so stale alerts aren't delivered hours later
      },
    });

    logger.info("Dispatched FCM Salah alert", {
      topic,
      dateIso: payload.dateIso,
      prayer: payload.prayer,
      alertType: payload.alertType,
      messageId,
    });

    res.status(200).json({ ok: true, messageId });
  }
);
