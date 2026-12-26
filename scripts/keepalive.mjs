#!/usr/bin/env node
/**
 * Keep-alive pinger for free public servers (Render, Koyeb, Railway).
 * Pings TARGET_URL/health every 5 minutes (default 300000 ms) to prevent idle sleep.
 *
 * Usage:
 *   TARGET_URL=https://oprygram-server.onrender.com node scripts/keepalive.mjs
 */

const rawUrl = (process.env.TARGET_URL || process.argv[2] || "").trim().replace(/\/+$/, "");
if (!rawUrl) {
  console.error("Usage: TARGET_URL=https://your-app.onrender.com node scripts/keepalive.mjs");
  process.exit(1);
}

const intervalMs = Math.max(60_000, Number(process.env.PING_INTERVAL_MS || 5 * 60 * 1000));
const healthUrl = `${rawUrl}/health`;

async function ping() {
  const started = Date.now();
  try {
    const res = await fetch(healthUrl, { method: "GET", signal: AbortSignal.timeout(15_000) });
    const ms = Date.now() - started;
    console.log(`[${new Date().toISOString()}] PING ${healthUrl} -> ${res.status} (${ms}ms)`);
  } catch (err) {
    console.error(`[${new Date().toISOString()}] PING ERROR ${healthUrl}:`, err?.message || err);
  }
}

console.log(`DamonGram Keep-Alive started for ${healthUrl} (every ${Math.round(intervalMs / 1000)}s)`);
ping();
setInterval(ping, intervalMs);
