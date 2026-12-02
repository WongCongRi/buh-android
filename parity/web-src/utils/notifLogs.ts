export type NotificationLogSource = 'client' | 'sw' | 'server';
export type NotificationLogLevel = 'info' | 'warn' | 'error';

export interface NotificationLogEntry {
  id: string;
  ts: number;
  source: NotificationLogSource;
  level: NotificationLogLevel;
  event: string;
  message: string;
  detail?: string;
}

export interface ServerPushDiagnostics {
  bootId: string;
  startedAt: number;
  uptimeSec: number;
  persistentVapid: boolean;
  vapidFingerprint: string;
  subscriptionRegistered: boolean;
  ownedDeviceCount: number;
  scheduledCount: number;
  nextScheduled: Array<{
    taskId: string;
    reminderId: string;
    title: string;
    triggerAtMs: number;
  }>;
  serverNowMs: number;
}

export interface LocalSwDiagnostics {
  scheduledCount: number;
  nextScheduled: Array<{
    taskId: string;
    reminderId: string;
    title: string;
    triggerAtMs: number;
  }>;
  firedKeyCount: number;
}

export const NOTIF_LOGS_LS_KEY = 'buh-notif-logs-v1';
export const NOTIF_LAST_ACTIVE_LS_KEY = 'buh-notif-last-active-v1';
export const SW_NOTIF_LOGS_CACHE = 'buh-notif-logs-v1';
export const SW_NOTIF_LOGS_URL = '/__buh_notif_logs__';
const SW_SCHEDULED_REMINDERS_CACHE = 'buh-scheduled-reminders-v1';
const SW_SCHEDULED_REMINDERS_URL = '/__buh_scheduled_reminders__';
const SW_FIRED_REMINDERS_CACHE = 'buh-fired-reminders-v1';
const SW_FIRED_REMINDERS_URL = '/__buh_fired_reminders__';

const MAX_LOCAL_LOGS = 400;
const ID_SAFE_RE = /[^a-zA-Z0-9_\-]/g;

export function sanitizeLogEntry(raw: unknown): NotificationLogEntry | null {
  if (!raw || typeof raw !== 'object') return null;
  const obj = raw as Record<string, unknown>;
  const rawId = typeof obj.id === 'string' ? obj.id.replace(ID_SAFE_RE, '-').slice(0, 128) : '';
  const ts = typeof obj.ts === 'number' && Number.isFinite(obj.ts) ? Math.round(obj.ts) : 0;
  const source: NotificationLogSource =
    obj.source === 'server' || obj.source === 'sw' || obj.source === 'client'
      ? obj.source
      : 'client';
  const level: NotificationLogLevel =
    obj.level === 'error' || obj.level === 'warn' || obj.level === 'info' ? obj.level : 'info';
  const event = typeof obj.event === 'string' ? obj.event.trim().slice(0, 64) : '';
  const message = typeof obj.message === 'string' ? obj.message.trim().slice(0, 320) : '';
  const detail =
    typeof obj.detail === 'string' && obj.detail.trim().length > 0
      ? obj.detail.trim().slice(0, 500)
      : undefined;

  if (!ts || !event) return null;
  const id = rawId || `${source}-${ts}-${Math.random().toString(36).slice(2, 7)}`;
  return detail ? { id, ts, source, level, event, message, detail } : { id, ts, source, level, event, message };
}

export function mergeNotificationLogs(
  ...groups: NotificationLogEntry[][]
): NotificationLogEntry[] {
  const byId = new Map<string, NotificationLogEntry>();
  for (const group of groups) {
    if (!Array.isArray(group)) continue;
    for (const raw of group) {
      const entry = sanitizeLogEntry(raw);
      if (!entry) continue;
      if (!byId.has(entry.id)) {
        byId.set(entry.id, entry);
      }
    }
  }
  return Array.from(byId.values())
    .sort((a, b) => a.ts - b.ts)
    .slice(-MAX_LOCAL_LOGS);
}

export function loadLocalNotifLogs(): NotificationLogEntry[] {
  if (typeof window === 'undefined') return [];
  try {
    const raw = window.localStorage.getItem(NOTIF_LOGS_LS_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return mergeNotificationLogs(parsed as NotificationLogEntry[]);
  } catch {
    return [];
  }
}

export function saveLocalNotifLogs(entries: NotificationLogEntry[]): NotificationLogEntry[] {
  const merged = mergeNotificationLogs(entries);
  if (typeof window !== 'undefined') {
    try {
      window.localStorage.setItem(NOTIF_LOGS_LS_KEY, JSON.stringify(merged));
    } catch {
      // Ignore storage quota errors
    }
  }
  return merged;
}

export function recordClientNotifLog(
  level: NotificationLogLevel,
  event: string,
  message: string,
  detail?: string
): NotificationLogEntry {
  const ts = Date.now();
  const entry: NotificationLogEntry = {
    id: `cl-${ts}-${Math.random().toString(36).slice(2, 7)}`,
    ts,
    source: 'client',
    level,
    event: event.slice(0, 64),
    message: message.slice(0, 320),
    ...(detail ? { detail: detail.slice(0, 500) } : {}),
  };
  try {
    const existing = loadLocalNotifLogs();
    saveLocalNotifLogs([...existing, entry]);
  } catch {
    // Ignore logging errors
  }
  return entry;
}

export function formatDurationShort(ms: number): string {
  const absSec = Math.max(0, Math.round(Math.abs(ms) / 1000));
  if (absSec < 60) return `${absSec}s`;
  const mins = Math.floor(absSec / 60);
  if (mins < 60) return `${mins}m ${absSec % 60}s`;
  const hrs = Math.floor(mins / 60);
  const remMin = mins % 60;
  if (hrs < 24) return `${hrs}h ${remMin}m`;
  const days = Math.floor(hrs / 24);
  return `${days}d ${hrs % 24}h`;
}

export function recordAppLifecycleHeartbeat(reason: 'open' | 'resume' | 'hidden'): void {
  if (typeof window === 'undefined') return;
  const now = Date.now();
  try {
    const prevRaw = window.localStorage.getItem(NOTIF_LAST_ACTIVE_LS_KEY);
    const prevTs = prevRaw ? Number(prevRaw) : 0;
    window.localStorage.setItem(NOTIF_LAST_ACTIVE_LS_KEY, String(now));

    if (reason === 'open' || reason === 'resume') {
      const gapMs = prevTs > 0 && now > prevTs ? now - prevTs : 0;
      const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'unknown';
      const perm = typeof Notification !== 'undefined' ? Notification.permission : 'unsupported';
      const standalone =
        window.matchMedia?.('(display-mode: standalone)')?.matches ||
        (window.navigator as unknown as { standalone?: boolean }).standalone === true;
      if (reason === 'open' || gapMs >= 5 * 60 * 1000) {
        recordClientNotifLog(
          'info',
          reason === 'open' ? 'client_app_open' : 'client_app_resume',
          gapMs >= 60_000
            ? `App ${reason === 'open' ? 'opened' : 'resumed'} after ${formatDurationShort(gapMs)} away`
            : `App ${reason === 'open' ? 'opened' : 'resumed'}`,
          `perm=${perm} online=${navigator.onLine} standalone=${standalone} tz=${tz}`
        );
      }
    }
  } catch {
    // Ignore storage errors
  }
}

export async function readSwNotifLogs(): Promise<NotificationLogEntry[]> {
  if (typeof window === 'undefined' || !('caches' in window)) return [];
  try {
    const cache = await window.caches.open(SW_NOTIF_LOGS_CACHE);
    const res = await cache.match(SW_NOTIF_LOGS_URL);
    if (!res) return [];
    const parsed = await res.json();
    return Array.isArray(parsed) ? mergeNotificationLogs(parsed as NotificationLogEntry[]) : [];
  } catch {
    return [];
  }
}

export async function readLocalSwDiagnostics(): Promise<LocalSwDiagnostics> {
  if (typeof window === 'undefined' || !('caches' in window)) {
    return { scheduledCount: 0, nextScheduled: [], firedKeyCount: 0 };
  }
  try {
    const [schedCache, firedCache] = await Promise.all([
      window.caches.open(SW_SCHEDULED_REMINDERS_CACHE),
      window.caches.open(SW_FIRED_REMINDERS_CACHE),
    ]);
    const [schedRes, firedRes] = await Promise.all([
      schedCache.match(SW_SCHEDULED_REMINDERS_URL),
      firedCache.match(SW_FIRED_REMINDERS_URL),
    ]);

    let scheduled: Array<{
      taskId: string;
      reminderId: string;
      title: string;
      triggerAtMs: number;
    }> = [];
    if (schedRes) {
      const parsed = await schedRes.json();
      if (Array.isArray(parsed)) {
        scheduled = parsed
          .filter(
            (r): r is { taskId: string; reminderId: string; title: string; triggerAtMs: number } =>
              Boolean(r) && typeof r.triggerAtMs === 'number' && Number.isFinite(r.triggerAtMs)
          )
          .sort((a, b) => a.triggerAtMs - b.triggerAtMs);
      }
    }

    let firedKeyCount = 0;
    if (firedRes) {
      const parsed = await firedRes.json();
      if (parsed && typeof parsed === 'object') {
        firedKeyCount = Object.keys(parsed as Record<string, unknown>).length;
      }
    }

    return {
      scheduledCount: scheduled.length,
      nextScheduled: scheduled.slice(0, 5),
      firedKeyCount,
    };
  } catch {
    return { scheduledCount: 0, nextScheduled: [], firedKeyCount: 0 };
  }
}

export async function fetchServerNotifLogs(opts: {
  authToken?: string | null;
  endpoint?: string | null;
}): Promise<{
  ok: boolean;
  logs: NotificationLogEntry[];
  diagnostics: ServerPushDiagnostics | null;
  error?: string;
}> {
  if (typeof navigator !== 'undefined' && !navigator.onLine) {
    return { ok: false, logs: [], diagnostics: null, error: 'Offline' };
  }
  if (!opts.authToken && !opts.endpoint) {
    return {
      ok: false,
      logs: [],
      diagnostics: null,
      error: 'Sign in or enable push notifications to fetch server logs.',
    };
  }

  const headers: Record<string, string> = { 'Content-Type': 'application/json' };
  if (opts.authToken) {
    headers.Authorization = `Bearer ${opts.authToken}`;
  }

  try {
    const resp = await fetch('/api/push/logs', {
      method: 'POST',
      headers,
      body: JSON.stringify(opts.endpoint ? { endpoint: opts.endpoint } : {}),
    });
    if (!resp.ok) {
      const errBody = (await resp.json().catch(() => null)) as { error?: string } | null;
      return {
        ok: false,
        logs: [],
        diagnostics: null,
        error: errBody?.error || `HTTP ${resp.status}`,
      };
    }
    const data = (await resp.json()) as {
      logs?: unknown[];
      diagnostics?: ServerPushDiagnostics;
    };
    const logs = Array.isArray(data.logs)
      ? mergeNotificationLogs(data.logs as NotificationLogEntry[])
      : [];
    return {
      ok: true,
      logs,
      diagnostics: data.diagnostics ?? null,
    };
  } catch (err: unknown) {
    return {
      ok: false,
      logs: [],
      diagnostics: null,
      error: err instanceof Error ? err.message : 'Network error',
    };
  }
}

export async function collectAndMergeAllNotifLogs(opts: {
  authToken?: string | null;
  endpoint?: string | null;
  cloudLogs?: NotificationLogEntry[];
}): Promise<{
  logs: NotificationLogEntry[];
  serverDiagnostics: ServerPushDiagnostics | null;
  swDiagnostics: LocalSwDiagnostics;
  serverError?: string;
}> {
  const [swLogs, swDiagnostics, serverRes] = await Promise.all([
    readSwNotifLogs(),
    readLocalSwDiagnostics(),
    fetchServerNotifLogs({ authToken: opts.authToken, endpoint: opts.endpoint }),
  ]);

  const localLogs = loadLocalNotifLogs();
  const merged = saveLocalNotifLogs(
    mergeNotificationLogs(localLogs, swLogs, serverRes.logs, opts.cloudLogs ?? [])
  );

  return {
    logs: merged,
    serverDiagnostics: serverRes.diagnostics,
    swDiagnostics,
    serverError: serverRes.ok ? undefined : serverRes.error,
  };
}

export async function clearAllLocalAndServerNotifLogs(opts: {
  authToken?: string | null;
  endpoint?: string | null;
}): Promise<void> {
  if (typeof window !== 'undefined') {
    try {
      window.localStorage.removeItem(NOTIF_LOGS_LS_KEY);
    } catch {
      // Ignore
    }
    try {
      if ('caches' in window) {
        const cache = await window.caches.open(SW_NOTIF_LOGS_CACHE);
        await cache.delete(SW_NOTIF_LOGS_URL);
      }
    } catch {
      // Ignore
    }
  }

  if ((opts.authToken || opts.endpoint) && (typeof navigator === 'undefined' || navigator.onLine)) {
    const headers: Record<string, string> = { 'Content-Type': 'application/json' };
    if (opts.authToken) {
      headers.Authorization = `Bearer ${opts.authToken}`;
    }
    try {
      await fetch('/api/push/logs/clear', {
        method: 'POST',
        headers,
        body: JSON.stringify(opts.endpoint ? { endpoint: opts.endpoint } : {}),
      });
    } catch {
      // Ignore offline errors
    }
  }
}

export function formatNotifLogsForExport(params: {
  logs: NotificationLogEntry[];
  permission: string;
  pushSubscribed: boolean;
  endpointHost: string | null;
  serverDiagnostics: ServerPushDiagnostics | null;
  swDiagnostics: LocalSwDiagnostics | null;
}): string {
  const tz =
    typeof Intl !== 'undefined' ? Intl.DateTimeFormat().resolvedOptions().timeZone : 'unknown';
  const payload = {
    exportedAt: new Date().toISOString(),
    timezone: tz,
    clientNowMs: Date.now(),
    userAgent: typeof navigator !== 'undefined' ? navigator.userAgent : '',
    standalone:
      typeof window !== 'undefined'
        ? Boolean(
            window.matchMedia?.('(display-mode: standalone)')?.matches ||
              (window.navigator as unknown as { standalone?: boolean }).standalone === true
          )
        : false,
    permission: params.permission,
    pushSubscribed: params.pushSubscribed,
    endpointHost: params.endpointHost,
    serverDiagnostics: params.serverDiagnostics,
    swDiagnostics: params.swDiagnostics,
    logs: params.logs.map((entry) => ({
      time: new Date(entry.ts).toISOString(),
      localTime: new Date(entry.ts).toLocaleString(),
      source: entry.source,
      level: entry.level,
      event: entry.event,
      message: entry.message,
      ...(entry.detail ? { detail: entry.detail } : {}),
    })),
  };
  return JSON.stringify(payload, null, 2);
}
