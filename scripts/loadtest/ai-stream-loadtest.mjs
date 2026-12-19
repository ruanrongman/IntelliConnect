#!/usr/bin/env node
/**
 * AI Streaming Chat Load Tester for IntelliConnect (`POST /api/v2/aiControl/stream`).
 *
 * Features:
 *   - Zero external dependencies (pure Node.js http/https)
 *   - Supports staged concurrency ramp-up (default: 50 -> 5000)
 *   - Measures TTFT (first `message` SSE event), E2E latency (`complete`), RPS, error breakdown
 *   - Automatic bottleneck detection & early stop (error rate / latency degradation / throughput collapse)
 *   - Exports structured JSON report for documentation and regression tracking
 */

import http from 'node:http';
import https from 'node:https';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { performance } from 'node:perf_hooks';

function parseArgs(argv) {
  const args = {
    baseUrl: 'http://127.0.0.1:8080',
    mockStatsUrl: 'http://127.0.0.1:18089/_stats',
    username: '',
    password: '',
    token: '',
    jwtSecret: '',
    role: '[ROLE_admin]',
    productId: 0,
    stages: [50, 100, 200, 400, 800, 1200, 2000, 3000, 5000],
    durationSec: 20,
    timeoutMs: 30000,
    cooldownSec: 3,
    maxErrorRate: 0.05,
    maxP95E2eMs: 10000,
    maxP95TtftMs: 5000,
    stopOnBottleneck: true,
    output: '',
    content: '你好，请简单介绍一下当前系统状态。',
    chatMode: 'request', // request | vu | shared
  };

  for (let i = 2; i < argv.length; i++) {
    const k = argv[i];
    const v = argv[i + 1];
    if (k === '--base-url' && v) { args.baseUrl = v.replace(/\/$/, ''); i++; }
    else if (k === '--mock-stats-url' && v) { args.mockStatsUrl = v; i++; }
    else if (k === '--username' && v) { args.username = v; i++; }
    else if (k === '--password' && v) { args.password = v; i++; }
    else if (k === '--token' && v) { args.token = v; i++; }
    else if (k === '--jwt-secret' && v) { args.jwtSecret = v; i++; }
    else if (k === '--role' && v) { args.role = v; i++; }
    else if (k === '--product-id' && v) { args.productId = Number(v); i++; }
    else if (k === '--stages' && v) {
      args.stages = v.split(',').map((s) => Number(s.trim())).filter((n) => n > 0);
      i++;
    }
    else if (k === '--duration' && v) { args.durationSec = Number(v); i++; }
    else if (k === '--timeout-ms' && v) { args.timeoutMs = Number(v); i++; }
    else if (k === '--cooldown' && v) { args.cooldownSec = Number(v); i++; }
    else if (k === '--max-error-rate' && v) { args.maxErrorRate = Number(v); i++; }
    else if (k === '--max-p95-e2e-ms' && v) { args.maxP95E2eMs = Number(v); i++; }
    else if (k === '--max-p95-ttft-ms' && v) { args.maxP95TtftMs = Number(v); i++; }
    else if (k === '--no-stop-on-bottleneck') { args.stopOnBottleneck = false; }
    else if (k === '--output' && v) { args.output = v; i++; }
    else if (k === '--content' && v) { args.content = v; i++; }
    else if (k === '--chat-mode' && v) { args.chatMode = v; i++; }
    else if (k === '--shared-chat') { args.chatMode = 'shared'; }
  }
  return args;
}

const config = parseArgs(process.argv);
const parsedBase = new URL(config.baseUrl);
const isHttps = parsedBase.protocol === 'https:';
const transport = isHttps ? https : http;
const agent = new transport.Agent({
  keepAlive: true,
  maxSockets: 20000,
  maxFreeSockets: 4096,
  keepAliveMsecs: 30000,
});

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function percentile(sortedArr, p) {
  if (!sortedArr.length) return 0;
  const idx = Math.min(sortedArr.length - 1, Math.max(0, Math.ceil((p / 100) * sortedArr.length) - 1));
  return Math.round(sortedArr[idx] * 10) / 10;
}

function summarizeLatencies(values) {
  if (!values.length) {
    return { count: 0, min: 0, avg: 0, p50: 0, p90: 0, p95: 0, p99: 0, max: 0 };
  }
  const sorted = [...values].sort((a, b) => a - b);
  const sum = sorted.reduce((acc, v) => acc + v, 0);
  return {
    count: sorted.length,
    min: Math.round(sorted[0] * 10) / 10,
    avg: Math.round((sum / sorted.length) * 10) / 10,
    p50: percentile(sorted, 50),
    p90: percentile(sorted, 90),
    p95: percentile(sorted, 95),
    p99: percentile(sorted, 99),
    max: Math.round(sorted[sorted.length - 1] * 10) / 10,
  };
}

function httpJson(method, fullUrl, bodyObj = null, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(fullUrl);
    const mod = u.protocol === 'https:' ? https : http;
    const payload = bodyObj ? JSON.stringify(bodyObj) : null;
    const reqHeaders = { ...headers };
    if (payload) {
      reqHeaders['Content-Type'] = 'application/json';
      reqHeaders['Content-Length'] = Buffer.byteLength(payload);
    }
    const req = mod.request(
      {
        hostname: u.hostname,
        port: u.port || (u.protocol === 'https:' ? 443 : 80),
        path: u.pathname + u.search,
        method,
        headers: reqHeaders,
        timeout: 15000,
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          const text = Buffer.concat(chunks).toString('utf8');
          let json = null;
          try { json = JSON.parse(text); } catch {}
          resolve({ status: res.statusCode, headers: res.headers, text, json });
        });
      }
    );
    req.on('timeout', () => {
      req.destroy(new Error('HTTP_TIMEOUT'));
    });
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

async function fetchMockStats() {
  if (!config.mockStatsUrl) return null;
  try {
    const res = await httpJson('GET', config.mockStatsUrl);
    return res.status === 200 ? res.json : null;
  } catch {
    return null;
  }
}

function signLocalJwt(secret, username, role) {
  const b64url = (obj) =>
    Buffer.from(typeof obj === 'string' ? obj : JSON.stringify(obj), 'utf8').toString('base64url');
  const alg = Buffer.byteLength(secret, 'utf8') >= 64 ? 'HS512' : 'HS256';
  const hashAlg = alg === 'HS512' ? 'sha512' : 'sha256';
  const nowSec = Math.floor(Date.now() / 1000);
  const header = b64url({ alg, typ: 'JWT' });
  const payload = b64url({
    sub: username,
    username,
    role,
    iat: nowSec,
    exp: nowSec + 3600 * 24,
  });
  const sig = crypto.createHmac(hashAlg, secret).update(`${header}.${payload}`).digest('base64url');
  return `${header}.${payload}.${sig}`;
}

async function resolveAuthAndProduct() {
  let token = config.token;
  if (!token && config.jwtSecret && config.username) {
    token = signLocalJwt(config.jwtSecret, config.username, config.role);
  }
  if (!token) {
    if (!config.username || !config.password) {
      throw new Error('Provide either --token or (--username and --password)');
    }
    const loginRes = await httpJson('POST', `${config.baseUrl}/api/v2/login`, {
      username: config.username,
      password: config.password,
    });
    if (loginRes.status !== 200) {
      throw new Error(`Login failed: HTTP ${loginRes.status} ${loginRes.text}`);
    }
    token =
      loginRes.headers.authorization ||
      loginRes.headers.token ||
      (loginRes.json && (loginRes.json.data?.token || loginRes.json.token || loginRes.json.data));
    if (typeof token !== 'string' || !token) {
      throw new Error(`Unable to extract JWT token from login response: ${loginRes.text}`);
    }
  }
  if (!token.startsWith('Bearer ')) {
    token = `Bearer ${token}`;
  }

  let productId = config.productId;
  if (!productId) {
    const prodRes = await httpJson('GET', `${config.baseUrl}/api/v2/Product`, null, {
      Authorization: token,
    });
    const list = prodRes.json?.data;
    if (Array.isArray(list) && list.length > 0 && list[0].id) {
      productId = Number(list[0].id);
    } else {
      throw new Error(`No product found for user and --product-id not specified. Response: ${prodRes.text}`);
    }
  }
  return { token, productId };
}

function buildMultipartForm(fields) {
  const boundary = '----ICLoadTestBoundary' + crypto.randomBytes(6).toString('hex');
  const lines = [];
  for (const [key, val] of Object.entries(fields)) {
    if (val === undefined || val === null) continue;
    lines.push(`--${boundary}`);
    lines.push(`Content-Disposition: form-data; name="${key}"`);
    lines.push('');
    lines.push(String(val));
  }
  lines.push(`--${boundary}--`);
  lines.push('');
  const body = Buffer.from(lines.join('\r\n'), 'utf8');
  return {
    contentType: `multipart/form-data; boundary=${boundary}`,
    body,
  };
}

function executeStreamRequest(token, productId, workerId, seq, workerChatId) {
  return new Promise((resolve) => {
    const start = performance.now();
    const streamId = `lt-${workerId}-${seq}-${crypto.randomBytes(3).toString('hex')}`;
    const chatId = config.chatMode === 'shared'
      ? `chatProduct${productId}`
      : config.chatMode === 'vu'
        ? workerChatId
        : `chatProduct${productId}debug${crypto.randomUUID()}`;

    const { contentType, body } = buildMultipartForm({
      productId,
      streamId,
      content: config.content,
      chatId,
    });

    let ttftMs = null;
    let ttfsMs = null;
    let firstByteMs = null;
    let messageEvents = 0;
    let streamedText = '';
    let usage = null;
    let sawComplete = false;
    let sseError = null;
    let settled = false;
    let sseBuffer = '';
    let currentEvent = 'message';
    const SENTENCE_END_RE = /[。！？；.!?\n]/;

    const finish = (outcome) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      const e2eMs = performance.now() - start;
      if (outcome.ok && ttfsMs === null && ttftMs !== null) {
        ttfsMs = e2eMs;
      }
      const streamSec = ttftMs !== null ? Math.max(0.001, (e2eMs - ttftMs) / 1000) : null;
      const replyChars = streamedText.length;
      const charsPerSec = streamSec && replyChars > 0 ? replyChars / streamSec : null;
      const completionTokens = usage && typeof usage.completionTokens === 'number'
        ? usage.completionTokens
        : null;
      const tokensPerSec = streamSec && completionTokens && completionTokens > 0
        ? completionTokens / streamSec
        : null;
      const llmLatencyMs = usage && typeof usage.latencyMs === 'number' && usage.latencyMs > 0
        ? usage.latencyMs
        : null;
      const backendOverheadMs = llmLatencyMs !== null ? Math.max(0, e2eMs - llmLatencyMs) : null;
      resolve({
        ok: outcome.ok,
        errorType: outcome.errorType || null,
        statusCode: outcome.statusCode || 0,
        firstByteMs,
        ttftMs,
        ttfsMs,
        e2eMs,
        llmLatencyMs,
        backendOverheadMs,
        replyChars,
        charsPerSec,
        tokensPerSec,
        usage,
        messageEvents,
      });
    };

    const req = transport.request(
      {
        hostname: parsedBase.hostname,
        port: parsedBase.port || (isHttps ? 443 : 80),
        path: '/api/v2/aiControl/stream',
        method: 'POST',
        agent,
        headers: {
          Authorization: token,
          Accept: 'text/event-stream',
          'Content-Type': contentType,
          'Content-Length': body.length,
        },
      },
      (res) => {
        if (firstByteMs === null) {
          firstByteMs = performance.now() - start;
        }
        const statusCode = res.statusCode || 0;
        if (statusCode !== 200) {
          res.resume();
          finish({ ok: false, statusCode, errorType: `HTTP_${statusCode}` });
          return;
        }

        res.setEncoding('utf8');
        res.on('data', (chunk) => {
          sseBuffer += chunk;
          let idx;
          while ((idx = sseBuffer.indexOf('\n')) !== -1) {
            const line = sseBuffer.slice(0, idx).replace(/\r$/, '');
            sseBuffer = sseBuffer.slice(idx + 1);

            if (line === '') {
              currentEvent = 'message';
              continue;
            }
            if (line.startsWith(':')) {
              continue;
            }
            if (line.startsWith('event:')) {
              currentEvent = line.slice(6).trim();
              continue;
            }
            if (line.startsWith('data:')) {
              const data = line.slice(5).trim();
              if (currentEvent === 'message') {
                messageEvents++;
                streamedText += data;
                if (ttftMs === null) {
                  ttftMs = performance.now() - start;
                }
                if (ttfsMs === null && SENTENCE_END_RE.test(data)) {
                  ttfsMs = performance.now() - start;
                }
              } else if (currentEvent === 'usage') {
                try {
                  usage = JSON.parse(data);
                } catch {
                  // ignore malformed usage payload
                }
              } else if (currentEvent === 'complete') {
                sawComplete = true;
                if (ttftMs === null) {
                  ttftMs = performance.now() - start;
                }
                if (ttfsMs === null) {
                  ttfsMs = performance.now() - start;
                }
              } else if (currentEvent === 'error') {
                sseError = data || 'SSE_ERROR';
              }
            }
          }
        });

        res.on('end', () => {
          if (sseError) {
            finish({ ok: false, statusCode, errorType: 'SSE_ERROR' });
          } else if (!sawComplete) {
            finish({ ok: false, statusCode, errorType: 'INCOMPLETE_STREAM' });
          } else {
            finish({ ok: true, statusCode });
          }
        });

        res.on('error', (err) => {
          finish({ ok: false, statusCode, errorType: `RES_${err.code || 'ERROR'}` });
        });
      }
    );

    const timer = setTimeout(() => {
      req.destroy(new Error('TIMEOUT'));
      finish({ ok: false, errorType: 'TIMEOUT' });
    }, config.timeoutMs);

    req.on('error', (err) => {
      finish({ ok: false, errorType: `NET_${err.code || err.message || 'ERROR'}` });
    });

    req.write(body);
    req.end();
  });
}

async function runStage(concurrency, token, productId) {
  const stageStart = performance.now();
  const deadline = stageStart + config.durationSec * 1000;
  const mockBefore = await fetchMockStats();

  const results = [];
  const errorBreakdown = {};

  async function worker(workerId) {
    const workerChatId = `chatProduct${productId}debug${crypto.randomUUID()}`;
    let seq = 0;
    while (performance.now() < deadline) {
      seq++;
      const res = await executeStreamRequest(token, productId, workerId, seq, workerChatId);
      results.push(res);
      if (!res.ok) {
        const key = res.errorType || 'UNKNOWN';
        errorBreakdown[key] = (errorBreakdown[key] || 0) + 1;
      }
    }
  }

  const workers = [];
  for (let i = 0; i < concurrency; i++) {
    workers.push(worker(i + 1));
  }
  await Promise.all(workers);

  const elapsedSec = Math.max(0.001, (performance.now() - stageStart) / 1000);
  const mockAfter = await fetchMockStats();

  const okResults = results.filter((r) => r.ok);
  const total = results.length;
  const success = okResults.length;
  const failed = total - success;
  const errorRate = total > 0 ? failed / total : 1;

  const firstByteList = okResults.map((r) => r.firstByteMs).filter((v) => v !== null);
  const ttftList = okResults.map((r) => r.ttftMs).filter((v) => v !== null);
  const ttfsList = okResults.map((r) => r.ttfsMs).filter((v) => v !== null);
  const e2eList = okResults.map((r) => r.e2eMs);
  const llmLatencyList = okResults.map((r) => r.llmLatencyMs).filter((v) => v !== null);
  const overheadList = okResults.map((r) => r.backendOverheadMs).filter((v) => v !== null);
  const charsPerSecList = okResults.map((r) => r.charsPerSec).filter((v) => v !== null);
  const tokensPerSecList = okResults.map((r) => r.tokensPerSec).filter((v) => v !== null);
  const usageList = okResults.map((r) => r.usage).filter((v) => v !== null);
  const totalChunks = okResults.reduce((acc, r) => acc + r.messageEvents, 0);
  const avgNum = (arr) =>
    arr.length > 0 ? Math.round((arr.reduce((a, b) => a + b, 0) / arr.length) * 100) / 100 : 0;

  let usageSummary = null;
  if (usageList.length > 0) {
    const sumPrompt = usageList.reduce((a, u) => a + (u.promptTokens || 0), 0);
    const sumCached = usageList.reduce((a, u) => a + (u.cachedTokens || 0), 0);
    const sumCompletion = usageList.reduce((a, u) => a + (u.completionTokens || 0), 0);
    const sumReasoning = usageList.reduce((a, u) => a + (u.reasoningTokens || 0), 0);
    usageSummary = {
      samples: usageList.length,
      avgPromptTokens: Math.round((sumPrompt / usageList.length) * 10) / 10,
      avgCachedTokens: Math.round((sumCached / usageList.length) * 10) / 10,
      avgCompletionTokens: Math.round((sumCompletion / usageList.length) * 10) / 10,
      avgReasoningTokens: Math.round((sumReasoning / usageList.length) * 10) / 10,
      cacheHitRate: sumPrompt > 0 ? Math.round((sumCached / sumPrompt) * 10000) / 10000 : 0,
    };
  }

  return {
    concurrency,
    elapsedSec: Math.round(elapsedSec * 100) / 100,
    totalRequests: total,
    successRequests: success,
    failedRequests: failed,
    errorRate: Math.round(errorRate * 10000) / 10000,
    rps: Math.round((success / elapsedSec) * 100) / 100,
    totalRps: Math.round((total / elapsedSec) * 100) / 100,
    chunksPerSec: Math.round((totalChunks / elapsedSec) * 100) / 100,
    firstByteMs: summarizeLatencies(firstByteList),
    ttftMs: summarizeLatencies(ttftList),
    ttfsMs: summarizeLatencies(ttfsList),
    e2eMs: summarizeLatencies(e2eList),
    llmLatencyMs: summarizeLatencies(llmLatencyList),
    backendOverheadMs: summarizeLatencies(overheadList),
    avgCharsPerSec: avgNum(charsPerSecList),
    avgTokensPerSec: avgNum(tokensPerSecList),
    usageSummary,
    errorBreakdown,
    mockLlmDelta: mockBefore && mockAfter
      ? {
          requests: mockAfter.stats.totalRequests - mockBefore.stats.totalRequests,
          peakActive: mockAfter.stats.peakActiveRequests,
          aborted: mockAfter.stats.abortedRequests - mockBefore.stats.abortedRequests,
        }
      : null,
  };
}

function evaluateBottleneck(stage, history) {
  const reasons = [];

  if (stage.errorRate > config.maxErrorRate) {
    reasons.push(
      `错误率达到 ${(stage.errorRate * 100).toFixed(2)}%（超过阈值 ${(config.maxErrorRate * 100).toFixed(1)}%）`
    );
  }
  if (stage.e2eMs.p95 > config.maxP95E2eMs) {
    reasons.push(`E2E P95 延迟达到 ${stage.e2eMs.p95}ms（超过阈值 ${config.maxP95E2eMs}ms）`);
  }
  if (stage.ttftMs.p95 > config.maxP95TtftMs) {
    reasons.push(`TTFT P95 首字延迟达到 ${stage.ttftMs.p95}ms（超过阈值 ${config.maxP95TtftMs}ms）`);
  }

  if (history.length >= 2) {
    const prev = history[history.length - 1];
    const prev2 = history[history.length - 2];
    const peakRps = Math.max(...history.map((h) => h.rps));
    if (
      stage.rps < peakRps * 0.85 &&
      prev.rps <= prev2.rps * 1.05 &&
      stage.e2eMs.p95 > prev.e2eMs.p95 * 1.4
    ) {
      reasons.push(
        `吞吐进入拐点/下降（当前 ${stage.rps} req/s < 峰值 ${peakRps} req/s）且 E2E P95 延迟激增至 ${stage.e2eMs.p95}ms`
      );
    }
  }

  if (history.length >= 1) {
    const baseline = history[0];
    if (
      baseline.e2eMs.p95 > 0 &&
      stage.e2eMs.p95 > baseline.e2eMs.p95 * 8 &&
      stage.rps <= baseline.rps * 1.15
    ) {
      reasons.push(
        `相较初始梯度（${baseline.concurrency} 并发）延迟放大 ${(stage.e2eMs.p95 / baseline.e2eMs.p95).toFixed(1)}x，但吞吐几乎不再增长（${baseline.rps} -> ${stage.rps} req/s），系统已严重排队`
      );
    }
  }

  return reasons;
}

function formatStageLine(s) {
  let line =
    `[C=${String(s.concurrency).padStart(4)}] ` +
    `ok=${s.successRequests}/${s.totalRequests} ` +
    `err=${(s.errorRate * 100).toFixed(2)}% | ` +
    `RPS=${s.rps.toFixed(1)} | ` +
    `TTFT(p50/p95)=${s.ttftMs.p50}/${s.ttftMs.p95}ms | ` +
    `TTFS(p50/p95)=${s.ttfsMs.p50}/${s.ttfsMs.p95}ms | ` +
    `E2E(p50/p95)=${s.e2eMs.p50}/${s.e2eMs.p95}ms`;
  if (s.avgTokensPerSec > 0 || s.avgCharsPerSec > 0) {
    line += ` | speed=${s.avgCharsPerSec}ch/s`;
    if (s.avgTokensPerSec > 0) {
      line += ` (${s.avgTokensPerSec}tok/s)`;
    }
  }
  if (s.usageSummary) {
    line +=
      ` | tok(in/out/cache)=${s.usageSummary.avgPromptTokens}/${s.usageSummary.avgCompletionTokens}/${(s.usageSummary.cacheHitRate * 100).toFixed(1)}%`;
  }
  if (s.backendOverheadMs && s.backendOverheadMs.count > 0) {
    line += ` | overhead(p50)=${s.backendOverheadMs.p50}ms`;
  }
  return line;
}

async function main() {
  console.log('=== IntelliConnect AI Stream Load Test ===');
  console.log(`Target: ${config.baseUrl}/api/v2/aiControl/stream`);
  console.log(`Stages: ${config.stages.join(', ')} | Duration/stage: ${config.durationSec}s | Timeout: ${config.timeoutMs}ms`);

  const { token, productId } = await resolveAuthAndProduct();
  console.log(`Auth OK | productId=${productId}\n`);

  const report = {
    startedAt: new Date().toISOString(),
    config: {
      baseUrl: config.baseUrl,
      productId,
      stages: config.stages,
      durationSec: config.durationSec,
      timeoutMs: config.timeoutMs,
      maxErrorRate: config.maxErrorRate,
      maxP95E2eMs: config.maxP95E2eMs,
      maxP95TtftMs: config.maxP95TtftMs,
      chatMode: config.chatMode,
    },
    stages: [],
    stoppedEarly: false,
    bottleneckStage: null,
    bottleneckReasons: [],
  };

  for (const concurrency of config.stages) {
    console.log(`>>> Running stage concurrency=${concurrency} for ${config.durationSec}s ...`);
    const result = await runStage(concurrency, token, productId);
    console.log(formatStageLine(result));
    if (Object.keys(result.errorBreakdown).length > 0) {
      console.log(`    Errors: ${JSON.stringify(result.errorBreakdown)}`);
    }

    const reasons = evaluateBottleneck(result, report.stages);
    report.stages.push(result);

    if (reasons.length > 0 && config.stopOnBottleneck) {
      report.stoppedEarly = true;
      report.bottleneckStage = concurrency;
      report.bottleneckReasons = reasons;
      console.log(`\n!!! BOTTLENECK DETECTED at concurrency=${concurrency}:`);
      for (const r of reasons) console.log(`    - ${r}`);
      console.log('!!! Stopping ramp-up early to protect local environment.\n');
      break;
    }

    if (concurrency !== config.stages[config.stages.length - 1] && config.cooldownSec > 0) {
      await sleep(config.cooldownSec * 1000);
    }
  }

  report.finishedAt = new Date().toISOString();

  if (config.output) {
    fs.mkdirSync(path.dirname(config.output), { recursive: true });
    fs.writeFileSync(config.output, JSON.stringify(report, null, 2), 'utf8');
    console.log(`Report saved to: ${config.output}`);
  }
}

main().catch((err) => {
  console.error('[LoadTest Fatal]', err);
  process.exit(1);
});
