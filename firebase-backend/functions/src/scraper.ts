import * as zlib from "node:zlib";
import * as admin from "firebase-admin";

export type PrayerName = "FAJR" | "DHUHR" | "ASR" | "MAGHRIB" | "ISHA";

export interface DailyTimetable {
  dateIso: string;
  fajrStart: string;
  fajrJamaat: string;
  sunrise: string;
  dhuhrStart: string;
  dhuhrJamaat: string;
  asrStart: string;
  asrJamaat: string;
  maghribStart: string;
  maghribJamaat: string;
  ishaStart: string;
  ishaJamaat: string;
  hijriDate: string;
  sourceLabel: string;
  fetchedAtMillis: number;
}

const USER_AGENT =
  "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36";

const LONDON_FORMATTER = new Intl.DateTimeFormat("en-GB", {
  timeZone: "Europe/London",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hour12: false,
});

function extractDatePartsFromLondon(epochMs: number): {
  year: number;
  month: number;
  day: number;
  hour: number;
  minute: number;
  second: number;
} {
  const parts = LONDON_FORMATTER.formatToParts(new Date(epochMs));
  const map: Record<string, number> = {};
  for (const part of parts) {
    if (part.type !== "literal") {
      map[part.type] = Number.parseInt(part.value, 10);
    }
  }
  return {
    year: map.year,
    month: map.month,
    day: map.day,
    hour: map.hour === 24 ? 0 : map.hour,
    minute: map.minute,
    second: map.second,
  };
}

export function todayIsoEuropeLondon(nowMs: number = Date.now()): string {
  const p = extractDatePartsFromLondon(nowMs);
  return `${String(p.year).padStart(4, "0")}-${String(p.month).padStart(2, "0")}-${String(p.day).padStart(2, "0")}`;
}

export function addDaysIso(dateIso: string, deltaDays: number): string {
  const [y, m, d] = dateIso.split("-").map((v) => Number.parseInt(v, 10));
  const utc = new Date(Date.UTC(y, m - 1, d + deltaDays, 12, 0, 0));
  return `${String(utc.getUTCFullYear()).padStart(4, "0")}-${String(utc.getUTCMonth() + 1).padStart(2, "0")}-${String(utc.getUTCDate()).padStart(2, "0")}`;
}

/**
 * Converts a YYYY-MM-DD + HH:mm wall-clock time in Europe/London (GMT/BST)
 * into an exact UTC epoch timestamp in milliseconds.
 */
export function europeLondonToUtcMillis(dateIso: string, time24: string): number {
  const [year, month, day] = dateIso.split("-").map((v) => Number.parseInt(v, 10));
  const [hour, minute] = time24.split(":").map((v) => Number.parseInt(v, 10));
  const targetAsUtc = Date.UTC(year, month - 1, day, hour, minute, 0, 0);

  const p1 = extractDatePartsFromLondon(targetAsUtc);
  const offset1 = Date.UTC(p1.year, p1.month - 1, p1.day, p1.hour, p1.minute, 0, 0) - targetAsUtc;
  const candidate = targetAsUtc - offset1;

  const p2 = extractDatePartsFromLondon(candidate);
  const offset2 = Date.UTC(p2.year, p2.month - 1, p2.day, p2.hour, p2.minute, 0, 0) - candidate;
  return targetAsUtc - offset2;
}

export function parseMinutesOfDay(time24: string): number | null {
  const match = /^(\d{1,2}):(\d{2})(?:\s*(AM|PM))?$/i.exec(time24.trim());
  if (!match) return null;
  let hour = Number.parseInt(match[1], 10);
  const minute = Number.parseInt(match[2], 10);
  const amPm = (match[3] || "").toUpperCase();
  if (amPm === "PM" && hour < 12) hour += 12;
  if (amPm === "AM" && hour === 12) hour = 0;
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
  return hour * 60 + minute;
}

export function minutesToTime24(minutesOfDay: number): string {
  const norm = ((minutesOfDay % 1440) + 1440) % 1440;
  const h = Math.floor(norm / 60);
  const m = norm % 60;
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}

export function normalizeMosqueTime(raw: string, prayer: PrayerName | null): string | null {
  const match = /(\d{1,2})[:.](\d{2})(?:\s*(AM|PM))?/i.exec(raw.trim());
  if (!match) return null;
  let hour = Number.parseInt(match[1], 10);
  const minute = Number.parseInt(match[2], 10);
  const amPm = (match[3] || "").toUpperCase();

  if (amPm === "PM" && hour < 12) hour += 12;
  else if (amPm === "AM" && hour === 12) hour = 0;
  else if (!amPm && prayer !== null) {
    if (prayer === "FAJR" && hour === 12) hour = 0;
    else if (prayer === "DHUHR" && hour >= 1 && hour <= 10) hour += 12;
    else if ((prayer === "ASR" || prayer === "MAGHRIB" || prayer === "ISHA") && hour >= 1 && hour <= 11) {
      hour += 12;
    }
  }
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
  return `${String(hour).padStart(2, "0")}:${String(minute).padStart(2, "0")}`;
}

export function defaultJamaatFromStart(start24: string, prayer: PrayerName): string {
  const mins = parseMinutesOfDay(start24);
  if (mins === null) return start24;
  switch (prayer) {
    case "FAJR":
      return minutesToTime24(mins + 25);
    case "DHUHR":
      return minutesToTime24(Math.max(mins + 30, 12 * 60 + 45));
    case "ASR":
      return minutesToTime24(mins + 25);
    case "MAGHRIB":
      return minutesToTime24(mins + 3);
    case "ISHA":
      return minutesToTime24(mins + 30);
  }
}

async function fetchWithTimeout(url: string, timeoutMs: number = 7000): Promise<Response | null> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      headers: { "User-Agent": USER_AGENT },
      signal: controller.signal,
    });
    if (!res.ok) return null;
    return res;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

async function fetchHtml(url: string, failedHosts: Set<string>): Promise<string | null> {
  let host = "";
  try {
    host = new URL(url).host.toLowerCase();
  } catch {
    return null;
  }
  if (failedHosts.has(host)) return null;
  const res = await fetchWithTimeout(url);
  if (!res) {
    failedHosts.add(host);
    return null;
  }
  try {
    return await res.text();
  } catch {
    return null;
  }
}

async function fetchPossiblyGzippedText(url: string, failedHosts: Set<string>): Promise<string | null> {
  let host = "";
  try {
    host = new URL(url).host.toLowerCase();
  } catch {
    return null;
  }
  if (failedHosts.has(host)) return null;
  const res = await fetchWithTimeout(url);
  if (!res) {
    failedHosts.add(host);
    return null;
  }
  try {
    const buf = Buffer.from(await res.arrayBuffer());
    if (buf.length >= 2 && buf[0] === 0x1f && buf[1] === 0x8b) {
      return zlib.gunzipSync(buf).toString("utf8");
    }
    return buf.toString("utf8");
  } catch {
    return null;
  }
}

function stripTags(raw: string): string {
  return raw.replace(/<[^>]+>/g, " ").replace(/&nbsp;/g, " ").replace(/\s+/g, " ").trim();
}

function stripTagsToLines(html: string): string {
  return html
    .replace(/<script[\s\S]*?<\/script>/gi, "\n")
    .replace(/<style[\s\S]*?<\/style>/gi, "\n")
    .replace(/<\/?(?:tr|div|li|p|br|h[1-6])[^>]*>/gi, "\n")
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/g, " ")
    .replace(/[ \t]+/g, " ");
}

function extractTimeToken(text: string): string | null {
  const m = /\b\d{1,2}[:.]\d{2}(?:\s*(?:AM|PM))?\b/i.exec(text);
  return m ? m[0] : null;
}

function parseCentralMosqueCards(html: string, dateIso: string, sourceLabel: string): DailyTimetable | null {
  if (!/prayer-start/i.test(html)) return null;
  const itemRegex =
    /<h3[^>]*>([\s\S]*?)<\/h3>[\s\S]*?<div[^>]*class=["'][^"']*prayer-start[^"']*["'][^>]*>([\s\S]*?)<\/div>(?:\s*<div[^>]*class=["'][^"']*prayer-jamaat[^"']*["'][^>]*>([\s\S]*?)<\/div>)?/gi;

  const map = new Map<string, { start: string; jamaat: string | null }>();
  for (const m of html.matchAll(itemRegex)) {
    const title = stripTags(m[1]).toLowerCase();
    const start = extractTimeToken(stripTags(m[2]));
    if (!start) continue;
    const jamaat = m[3] ? extractTimeToken(stripTags(m[3])) : null;
    map.set(title, { start, jamaat });
  }
  if (map.size === 0) return null;

  const lookup = (...keys: string[]) => {
    for (const k of keys) {
      for (const [entryKey, val] of map.entries()) {
        if (entryKey.includes(k)) return val;
      }
    }
    return null;
  };

  const fajr = lookup("fajr", "fajar");
  const sunrise = lookup("sunrise", "shurooq");
  const dhuhr = lookup("zuhr", "dhuhr", "zohr");
  const asr = lookup("asr");
  const maghrib = lookup("maghrib", "magrib");
  const isha = lookup("isha", "esha");
  if (!fajr || !sunrise || !dhuhr || !asr || !maghrib || !isha) return null;

  const fajrStart = normalizeMosqueTime(fajr.start, "FAJR");
  const sunriseT = normalizeMosqueTime(sunrise.start, "FAJR");
  const dhuhrStart = normalizeMosqueTime(dhuhr.start, "DHUHR");
  const asrStart = normalizeMosqueTime(asr.start, "ASR");
  const maghribStart = normalizeMosqueTime(maghrib.start, "MAGHRIB");
  const ishaStart = normalizeMosqueTime(isha.start, "ISHA");
  if (!fajrStart || !sunriseT || !dhuhrStart || !asrStart || !maghribStart || !ishaStart) return null;

  return {
    dateIso,
    fajrStart,
    fajrJamaat: (fajr.jamaat && normalizeMosqueTime(fajr.jamaat, "FAJR")) || defaultJamaatFromStart(fajrStart, "FAJR"),
    sunrise: sunriseT,
    dhuhrStart,
    dhuhrJamaat:
      (dhuhr.jamaat && normalizeMosqueTime(dhuhr.jamaat, "DHUHR")) || defaultJamaatFromStart(dhuhrStart, "DHUHR"),
    asrStart,
    asrJamaat: (asr.jamaat && normalizeMosqueTime(asr.jamaat, "ASR")) || defaultJamaatFromStart(asrStart, "ASR"),
    maghribStart,
    maghribJamaat:
      (maghrib.jamaat && normalizeMosqueTime(maghrib.jamaat, "MAGHRIB")) ||
      defaultJamaatFromStart(maghribStart, "MAGHRIB"),
    ishaStart,
    ishaJamaat: (isha.jamaat && normalizeMosqueTime(isha.jamaat, "ISHA")) || defaultJamaatFromStart(ishaStart, "ISHA"),
    hijriDate: "",
    sourceLabel,
    fetchedAtMillis: Date.now(),
  };
}

function cellMatchesTargetMonthYear(cell: string, targetMonth: number, targetYear: number): boolean {
  const lower = cell.toLowerCase();
  const yearMatch = /\b(20\d{2})\b/.exec(lower);
  if (yearMatch && Number.parseInt(yearMatch[1], 10) !== targetYear) return false;

  const months: Array<[number, string[]]> = [
    [1, ["january", "jan"]],
    [2, ["february", "feb"]],
    [3, ["march", "mar"]],
    [4, ["april", "apr"]],
    [5, ["may"]],
    [6, ["june", "jun"]],
    [7, ["july", "jul"]],
    [8, ["august", "aug"]],
    [9, ["september", "sep", "sept"]],
    [10, ["october", "oct"]],
    [11, ["november", "nov"]],
    [12, ["december", "dec"]],
  ];
  for (const [mNum, names] of months) {
    if (names.some((n) => new RegExp(`\\b${n}\\b`).test(lower))) {
      return mNum === targetMonth;
    }
  }
  return true;
}

function parseMonthlyTableFromHtml(html: string, dateIso: string, sourceLabel: string): DailyTimetable | null {
  const [targetYear, targetMonth, dayNum] = dateIso.split("-").map((v) => Number.parseInt(v, 10));
  const trMatches = [...html.matchAll(/<tr[^>]*>([\s\S]*?)<\/tr>/gi)];
  const rows = trMatches.map((m) =>
    [...m[1].matchAll(/<t[dh][^>]*>([\s\S]*?)<\/t[dh]>/gi)].map((c) => stripTags(c[1]))
  );
  const hasZawal = rows.some((r) => r.some((cell) => /zawal/i.test(cell)));

  for (const cells of rows) {
    if (cells.length < 10) continue;
    const dateCell = cells[0].trim();
    const dayMatch = /^(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)?\s*0?([1-9]|[12]\d|3[01])(?:st|nd|rd|th)?\b/i.exec(dateCell);
    if (!dayMatch || Number.parseInt(dayMatch[1], 10) !== dayNum) continue;
    if (!cellMatchesTargetMonthYear(dateCell, targetMonth, targetYear)) continue;

    const times = cells.slice(1).map((c) => extractTimeToken(c)).filter((t): t is string => Boolean(t));
    if (times.length >= 12 || (hasZawal && times.length >= 12)) {
      const fajrStart = normalizeMosqueTime(times[0], "FAJR");
      const fajrJamaat = normalizeMosqueTime(times[1], "FAJR");
      const sunrise = normalizeMosqueTime(times[2], "FAJR");
      const dhuhrStart = normalizeMosqueTime(times[4], "DHUHR");
      const dhuhrJamaat = normalizeMosqueTime(times[5], "DHUHR");
      const asrStart = normalizeMosqueTime(times[6], "ASR");
      const asrJamaat = normalizeMosqueTime(times[7], "ASR");
      const maghribStart = normalizeMosqueTime(times[8], "MAGHRIB");
      const maghribJamaat = normalizeMosqueTime(times[9], "MAGHRIB");
      const ishaStart = normalizeMosqueTime(times[10], "ISHA");
      const ishaJamaat = normalizeMosqueTime(times[11], "ISHA");
      if (
        fajrStart &&
        fajrJamaat &&
        sunrise &&
        dhuhrStart &&
        dhuhrJamaat &&
        asrStart &&
        asrJamaat &&
        maghribStart &&
        maghribJamaat &&
        ishaStart &&
        ishaJamaat
      ) {
        return {
          dateIso,
          fajrStart,
          fajrJamaat,
          sunrise,
          dhuhrStart,
          dhuhrJamaat,
          asrStart,
          asrJamaat,
          maghribStart,
          maghribJamaat,
          ishaStart,
          ishaJamaat,
          hijriDate: "",
          sourceLabel,
          fetchedAtMillis: Date.now(),
        };
      }
    } else if (times.length === 11) {
      const fajrStart = normalizeMosqueTime(times[0], "FAJR");
      const fajrJamaat = normalizeMosqueTime(times[1], "FAJR");
      const sunrise = normalizeMosqueTime(times[2], "FAJR");
      const dhuhrStart = normalizeMosqueTime(times[3], "DHUHR");
      const dhuhrJamaat = normalizeMosqueTime(times[4], "DHUHR");
      const asrStart = normalizeMosqueTime(times[5], "ASR");
      const asrJamaat = normalizeMosqueTime(times[6], "ASR");
      const maghribStart = normalizeMosqueTime(times[7], "MAGHRIB");
      const maghribJamaat = normalizeMosqueTime(times[8], "MAGHRIB");
      const ishaStart = normalizeMosqueTime(times[9], "ISHA");
      const ishaJamaat = normalizeMosqueTime(times[10], "ISHA");
      if (
        fajrStart &&
        fajrJamaat &&
        sunrise &&
        dhuhrStart &&
        dhuhrJamaat &&
        asrStart &&
        asrJamaat &&
        maghribStart &&
        maghribJamaat &&
        ishaStart &&
        ishaJamaat
      ) {
        return {
          dateIso,
          fajrStart,
          fajrJamaat,
          sunrise,
          dhuhrStart,
          dhuhrJamaat,
          asrStart,
          asrJamaat,
          maghribStart,
          maghribJamaat,
          ishaStart,
          ishaJamaat,
          hijriDate: "",
          sourceLabel,
          fetchedAtMillis: Date.now(),
        };
      }
    }
  }
  return null;
}

function parsePillarsCityScheduleJson(html: string, dateIso: string, sourceLabel: string): DailyTimetable | null {
  const escaped = dateIso.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const match = new RegExp(`["']${escaped}["']\\s*:\\s*["']([^"']+)["']`).exec(html);
  if (!match) return null;

  const times = match[1]
    .trim()
    .split(/\s+/)
    .filter((tok) => extractTimeToken(tok) !== null);
  if (times.length < 6) return null;

  const fajrStart = normalizeMosqueTime(times[0], "FAJR");
  const sunrise = normalizeMosqueTime(times[1], "FAJR");
  const dhuhrStart = normalizeMosqueTime(times[2], "DHUHR");
  const asrStart = normalizeMosqueTime(times.length >= 7 ? times[4] : times[3], "ASR");
  const maghribStart = normalizeMosqueTime(times[times.length - 2], "MAGHRIB");
  const ishaStart = normalizeMosqueTime(times[times.length - 1], "ISHA");
  if (!fajrStart || !sunrise || !dhuhrStart || !asrStart || !maghribStart || !ishaStart) return null;

  return {
    dateIso,
    fajrStart,
    fajrJamaat: defaultJamaatFromStart(fajrStart, "FAJR"),
    sunrise,
    dhuhrStart,
    dhuhrJamaat: defaultJamaatFromStart(dhuhrStart, "DHUHR"),
    asrStart,
    asrJamaat: defaultJamaatFromStart(asrStart, "ASR"),
    maghribStart,
    maghribJamaat: defaultJamaatFromStart(maghribStart, "MAGHRIB"),
    ishaStart,
    ishaJamaat: defaultJamaatFromStart(ishaStart, "ISHA"),
    hijriDate: "",
    sourceLabel,
    fetchedAtMillis: Date.now(),
  };
}

function parsePillarsAthanIqamaLabels(html: string, dateIso: string, sourceLabel: string): DailyTimetable | null {
  if (!/athan/i.test(html) || !/iqama/i.test(html)) return null;
  const text = stripTagsToLines(html);
  const pairFor = (...names: string[]) => {
    const r = new RegExp(`\\b(?:${names.join("|")})\\b,\\s*athan\\s+(\\d{1,2}:\\d{2})(?:,\\s*iqama\\s+(\\d{1,2}:\\d{2}))?`, "i");
    const m = r.exec(text);
    return m ? { start: m[1], jamaat: m[2] || null } : null;
  };
  const fajr = pairFor("fajr");
  const sunrise = pairFor("sunrise");
  const dhuhr = pairFor("dhuhr", "zuhr");
  const asr = pairFor("asr");
  const maghrib = pairFor("maghrib");
  const isha = pairFor("isha");
  if (!fajr || !sunrise || !dhuhr || !asr || !maghrib || !isha) return null;

  const fajrStart = normalizeMosqueTime(fajr.start, "FAJR");
  const sunriseT = normalizeMosqueTime(sunrise.start, "FAJR");
  const dhuhrStart = normalizeMosqueTime(dhuhr.start, "DHUHR");
  const asrStart = normalizeMosqueTime(asr.start, "ASR");
  const maghribStart = normalizeMosqueTime(maghrib.start, "MAGHRIB");
  const ishaStart = normalizeMosqueTime(isha.start, "ISHA");
  if (!fajrStart || !sunriseT || !dhuhrStart || !asrStart || !maghribStart || !ishaStart) return null;

  return {
    dateIso,
    fajrStart,
    fajrJamaat: (fajr.jamaat && normalizeMosqueTime(fajr.jamaat, "FAJR")) || defaultJamaatFromStart(fajrStart, "FAJR"),
    sunrise: sunriseT,
    dhuhrStart,
    dhuhrJamaat:
      (dhuhr.jamaat && normalizeMosqueTime(dhuhr.jamaat, "DHUHR")) || defaultJamaatFromStart(dhuhrStart, "DHUHR"),
    asrStart,
    asrJamaat: (asr.jamaat && normalizeMosqueTime(asr.jamaat, "ASR")) || defaultJamaatFromStart(asrStart, "ASR"),
    maghribStart,
    maghribJamaat:
      (maghrib.jamaat && normalizeMosqueTime(maghrib.jamaat, "MAGHRIB")) ||
      defaultJamaatFromStart(maghribStart, "MAGHRIB"),
    ishaStart,
    ishaJamaat: (isha.jamaat && normalizeMosqueTime(isha.jamaat, "ISHA")) || defaultJamaatFromStart(ishaStart, "ISHA"),
    hijriDate: "",
    sourceLabel,
    fetchedAtMillis: Date.now(),
  };
}

function parseMasjid247Json(jsonText: string, dateIso: string): DailyTimetable | null {
  const [targetYear, targetMonth, targetDay] = dateIso.split("-").map((v) => Number.parseInt(v, 10));
  const cleanJson = jsonText.replace(/^\uFEFF/, "").trim();
  let parsed: {
    year?: number;
    month?: number;
    days?: Array<{
      date?: string;
      hijriDate?: { formattedDate?: string };
      begFajr?: string;
      jamFajr?: string;
      sunrise?: string;
      begDhuhr?: string;
      jamDhuhr?: string;
      begAsar?: string;
      jamAsar?: string;
      begMaghrib?: string;
      jamMaghrib?: string;
      begEsha?: string;
      jamEsha?: string;
    }>;
  };
  try {
    parsed = JSON.parse(cleanJson);
  } catch {
    return null;
  }

  if (parsed.year !== undefined && parsed.year !== targetYear) return null;
  if (parsed.month !== undefined && parsed.month !== targetMonth) return null;

  const dayDto = parsed.days?.find((d) => Number.parseInt((d.date || "").trim(), 10) === targetDay);
  if (!dayDto) return null;

  const fajrStart = normalizeMosqueTime(dayDto.begFajr || "", "FAJR");
  const dhuhrStart = normalizeMosqueTime(dayDto.begDhuhr || "", "DHUHR");
  const asrStart = normalizeMosqueTime(dayDto.begAsar || "", "ASR");
  const maghribStart = normalizeMosqueTime(dayDto.begMaghrib || "", "MAGHRIB");
  const ishaStart = normalizeMosqueTime(dayDto.begEsha || "", "ISHA");
  if (!fajrStart || !dhuhrStart || !asrStart || !maghribStart || !ishaStart) return null;

  const rawSunrise = (dayDto.sunrise || "").trim();
  const sunrise = rawSunrise ? normalizeMosqueTime(rawSunrise, "FAJR") || "" : "";
  const rawHijri = (dayDto.hijriDate?.formattedDate || "").trim();
  const hijriDate = rawHijri && !/ah$/i.test(rawHijri) ? `${rawHijri} AH` : rawHijri;

  return {
    dateIso,
    fajrStart,
    fajrJamaat: normalizeMosqueTime(dayDto.jamFajr || "", "FAJR") || defaultJamaatFromStart(fajrStart, "FAJR"),
    sunrise,
    dhuhrStart,
    dhuhrJamaat: normalizeMosqueTime(dayDto.jamDhuhr || "", "DHUHR") || defaultJamaatFromStart(dhuhrStart, "DHUHR"),
    asrStart,
    asrJamaat: normalizeMosqueTime(dayDto.jamAsar || "", "ASR") || defaultJamaatFromStart(asrStart, "ASR"),
    maghribStart,
    maghribJamaat:
      normalizeMosqueTime(dayDto.jamMaghrib || "", "MAGHRIB") || defaultJamaatFromStart(maghribStart, "MAGHRIB"),
    ishaStart,
    ishaJamaat: normalizeMosqueTime(dayDto.jamEsha || "", "ISHA") || defaultJamaatFromStart(ishaStart, "ISHA"),
    hijriDate,
    sourceLabel: "Masjid 24/7 (Birmingham Central)",
    fetchedAtMillis: Date.now(),
  };
}

async function fetchAlAdhan(dateIso: string): Promise<DailyTimetable | null> {
  const [y, m, d] = dateIso.split("-");
  const ddMmYyyy = `${d}-${m}-${y}`;
  const url = `https://api.aladhan.com/v1/timings/${ddMmYyyy}?latitude=52.4735&longitude=-1.8944&method=2&school=1&timezonestring=Europe/London`;
  const res = await fetchWithTimeout(url, 8000);
  if (!res) return null;

  try {
    const json = (await res.json()) as {
      code?: number;
      data?: {
        timings?: Record<string, string>;
        date?: { hijri?: { day?: string; year?: string; month?: { en?: string } } };
      };
    };
    if (json.code !== 200 || !json.data?.timings) return null;
    const t = json.data.timings;
    const clean = (raw?: string) => {
      const mTime = /(\d{1,2}:\d{2})/.exec(raw || "");
      if (!mTime) return null;
      const [hh, mm] = mTime[1].split(":").map((x) => Number.parseInt(x, 10));
      return `${String(hh).padStart(2, "0")}:${String(mm).padStart(2, "0")}`;
    };

    const fajrStart = clean(t.Fajr);
    const sunrise = clean(t.Sunrise);
    const dhuhrStart = clean(t.Dhuhr);
    const asrStart = clean(t.Asr);
    const maghribStart = clean(t.Maghrib);
    const ishaStart = clean(t.Isha);
    if (!fajrStart || !sunrise || !dhuhrStart || !asrStart || !maghribStart || !ishaStart) return null;

    const h = json.data.date?.hijri;
    const hijriDate =
      h?.day && h?.year && h?.month?.en ? `${Number.parseInt(h.day, 10) || h.day} ${h.month.en} ${h.year} AH` : "";

    return {
      dateIso,
      fajrStart,
      fajrJamaat: defaultJamaatFromStart(fajrStart, "FAJR"),
      sunrise,
      dhuhrStart,
      dhuhrJamaat: defaultJamaatFromStart(dhuhrStart, "DHUHR"),
      asrStart,
      asrJamaat: defaultJamaatFromStart(asrStart, "ASR"),
      maghribStart,
      maghribJamaat: defaultJamaatFromStart(maghribStart, "MAGHRIB"),
      ishaStart,
      ishaJamaat: defaultJamaatFromStart(ishaStart, "ISHA"),
      hijriDate,
      sourceLabel: "AlAdhan API (Birmingham)",
      fetchedAtMillis: Date.now(),
    };
  } catch {
    return null;
  }
}

async function enrichMissingSunriseAndHijri(
  entity: DailyTimetable,
  dateIso: string,
  failedHosts: Set<string>
): Promise<DailyTimetable> {
  let sunrise = entity.sunrise;
  let hijriDate = entity.hijriDate;

  if (!sunrise) {
    const pillarsHtml = await fetchHtml("https://thepillarsapp.com/prayer-times/uk/birmingham/", failedHosts);
    const pillarsDay = pillarsHtml ? parsePillarsCityScheduleJson(pillarsHtml, dateIso, "Pillars") : null;
    if (pillarsDay?.sunrise) {
      sunrise = pillarsDay.sunrise;
    }
  }

  if (!sunrise || !hijriDate) {
    const aladhan = await fetchAlAdhan(dateIso);
    if (!sunrise && aladhan?.sunrise) sunrise = aladhan.sunrise;
    if (!hijriDate && aladhan?.hijriDate) hijriDate = aladhan.hijriDate;
  }

  if (!sunrise) {
    const fajrMins = parseMinutesOfDay(entity.fajrStart) ?? 360;
    sunrise = minutesToTime24(fajrMins + 89);
  }

  return { ...entity, sunrise, hijriDate };
}

/**
 * 4-Tier Birmingham Central Mosque Timetable Scraper for Cloud Functions:
 * Tier 1: centralmosque.org.uk (cards + monthly table)
 * Tier 2: Masjid 24/7 JSON API (ID 155) + HTML + Pillars
 * Tier 3: Firestore monthly_backups/{yyyy-MM} manual backup (if present)
 * Tier 4: AlAdhan API coordinates fallback (52.4735, -1.8944, Europe/London)
 */
export async function fetchBirminghamTimetable4Tier(
  dateIso: string,
  todayIso: string
): Promise<DailyTimetable | null> {
  const failedHosts = new Set<string>();
  const isToday = dateIso === todayIso;

  // Tier 1: Official Birmingham Central Mosque
  const tier1Urls = [
    "https://centralmosque.org.uk/timetable/",
    "https://centralmosque.org.uk/",
    "https://centralmosque.org.uk/monthly-timetable/",
    "https://centralmosque.org.uk/prayer-times/",
  ];
  for (const url of tier1Urls) {
    const html = await fetchHtml(url, failedHosts);
    if (!html) continue;
    const parsed =
      (isToday ? parseCentralMosqueCards(html, dateIso, "Birmingham Central Mosque") : null) ||
      parseMonthlyTableFromHtml(html, dateIso, "Birmingham Central Mosque");
    if (parsed) {
      return enrichMissingSunriseAndHijri(parsed, dateIso, failedHosts);
    }
  }

  // Tier 2a: Masjid 24/7 direct JSON CDN for Birmingham Central Mosque (ID 155)
  const [year, monthStr] = dateIso.split("-");
  const monthNum = Number.parseInt(monthStr, 10);
  for (const url of [
    `https://cdn.masjid247.com/jsonfiles/timetables/155/${year}/${monthNum}.json.gz`,
    `https://cdn.masjid247.com/jsonfiles/timetables/155/${year}/${monthStr}.json.gz`,
  ]) {
    const jsonText = await fetchPossiblyGzippedText(url, failedHosts);
    if (!jsonText) continue;
    const parsed = parseMasjid247Json(jsonText, dateIso);
    if (parsed) {
      return enrichMissingSunriseAndHijri(parsed, dateIso, failedHosts);
    }
  }

  // Tier 2b: Masjid 24/7 & Pillars HTML mirrors
  const secondaryUrls: Array<[string, string]> = [
    ["https://www.masjid247.com/prayertimes/gbr/birmingham/birmingham-central-mosque/monthly/155", "Masjid 24/7 (Birmingham Central)"],
    ["https://thepillarsapp.com/mosques/uk/birmingham/birmingham-central-mosque/", "Pillars (Birmingham Central)"],
    ["https://thepillarsapp.com/prayer-times/uk/birmingham/", "Pillars (Birmingham)"],
  ];
  for (const [url, label] of secondaryUrls) {
    const html = await fetchHtml(url, failedHosts);
    if (!html) continue;
    const parsed =
      parseMonthlyTableFromHtml(html, dateIso, label) ||
      parsePillarsCityScheduleJson(html, dateIso, label) ||
      (isToday ? parsePillarsAthanIqamaLabels(html, dateIso, label) : null);
    if (parsed) {
      return enrichMissingSunriseAndHijri(parsed, dateIso, failedHosts);
    }
  }

  // Tier 3: Optional Firestore manual monthly backup document (monthly_backups/{yyyy-MM})
  try {
    const monthKey = dateIso.slice(0, 7);
    const snap = await admin.firestore().collection("monthly_backups").doc(monthKey).get();
    if (snap.exists) {
      const days = snap.data()?.days as Record<string, Partial<DailyTimetable>> | undefined;
      const dayEntry = days?.[dateIso];
      if (dayEntry?.fajrStart && dayEntry.dhuhrStart && dayEntry.asrStart && dayEntry.maghribStart && dayEntry.ishaStart) {
        const entity: DailyTimetable = {
          dateIso,
          fajrStart: dayEntry.fajrStart,
          fajrJamaat: dayEntry.fajrJamaat || defaultJamaatFromStart(dayEntry.fajrStart, "FAJR"),
          sunrise: dayEntry.sunrise || "",
          dhuhrStart: dayEntry.dhuhrStart,
          dhuhrJamaat: dayEntry.dhuhrJamaat || defaultJamaatFromStart(dayEntry.dhuhrStart, "DHUHR"),
          asrStart: dayEntry.asrStart,
          asrJamaat: dayEntry.asrJamaat || defaultJamaatFromStart(dayEntry.asrStart, "ASR"),
          maghribStart: dayEntry.maghribStart,
          maghribJamaat: dayEntry.maghribJamaat || defaultJamaatFromStart(dayEntry.maghribStart, "MAGHRIB"),
          ishaStart: dayEntry.ishaStart,
          ishaJamaat: dayEntry.ishaJamaat || defaultJamaatFromStart(dayEntry.ishaStart, "ISHA"),
          hijriDate: dayEntry.hijriDate || "",
          sourceLabel: "Monthly Backup (Firestore)",
          fetchedAtMillis: Date.now(),
        };
        return enrichMissingSunriseAndHijri(entity, dateIso, failedHosts);
      }
    }
  } catch {
    // Ignore optional Tier 3 read failure and fall through to Tier 4
  }

  // Tier 4: AlAdhan API fallback
  return fetchAlAdhan(dateIso);
}
