#!/usr/bin/env node
/**
 * Local OpenAI-compatible Mock LLM Server for IntelliConnect AI stream load testing.
 *
 * Supports:
 *   - POST /v1/chat/completions and POST /chat/completions (stream=true SSE & stream=false JSON)
 *   - GET  /v1/models and GET /models
 *   - GET  /_stats (runtime telemetry)
 *   - POST /_reset (reset counters)
 */

import http from 'node:http';
import crypto from 'node:crypto';

function parseArgs(argv) {
  const args = {
    host: '127.0.0.1',
    port: 18089,
    ttftMs: 80,
    chunks: 12,
    chunkIntervalMs: 25,
    jitterMs: 10,
  };
  for (let i = 2; i < argv.length; i++) {
    const k = argv[i];
    const v = argv[i + 1];
    if (k === '--host' && v) { args.host = v; i++; }
    else if (k === '--port' && v) { args.port = Number(v); i++; }
    else if (k === '--ttft-ms' && v) { args.ttftMs = Number(v); i++; }
    else if (k === '--chunks' && v) { args.chunks = Number(v); i++; }
    else if (k === '--chunk-interval-ms' && v) { args.chunkIntervalMs = Number(v); i++; }
    else if (k === '--jitter-ms' && v) { args.jitterMs = Number(v); i++; }
  }
  return args;
}

const config = parseArgs(process.argv);

const CHUNK_TEXTS = [
  '你好！',
  '我是本地压测',
  '模拟大模型服务，',
  '用于验证',
  'IntelliConnect ',
  '流式对话接口在',
  '高并发场景下的',
  '吞吐能力、',
  '首字延迟与',
  '稳定性表现。',
  '当前链路正常，',
  '响应结束。',
];

const stats = {
  startedAt: new Date().toISOString(),
  totalRequests: 0,
  streamRequests: 0,
  nonStreamRequests: 0,
  activeRequests: 0,
  peakActiveRequests: 0,
  completedRequests: 0,
  abortedRequests: 0,
  errors: 0,
};

function sleep(ms) {
  if (ms <= 0) return Promise.resolve();
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function jittered(baseMs) {
  if (baseMs <= 0) return 0;
  if (config.jitterMs <= 0) return baseMs;
  const delta = (Math.random() * 2 - 1) * config.jitterMs;
  return Math.max(0, Math.round(baseMs + delta));
}

function buildReplyText(chunkCount) {
  const parts = [];
  for (let i = 0; i < chunkCount; i++) {
    parts.push(CHUNK_TEXTS[i % CHUNK_TEXTS.length]);
  }
  return parts;
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      try {
        const raw = Buffer.concat(chunks).toString('utf8');
        resolve(raw ? JSON.parse(raw) : {});
      } catch (err) {
        reject(err);
      }
    });
    req.on('error', reject);
  });
}

async function handleChatCompletions(req, res) {
  stats.totalRequests++;
  stats.activeRequests++;
  if (stats.activeRequests > stats.peakActiveRequests) {
    stats.peakActiveRequests = stats.activeRequests;
  }

  let closed = false;
  res.on('close', () => {
    if (!res.writableEnded) {
      closed = true;
    }
  });

  try {
    const body = await readJsonBody(req);
    const model = body.model || 'mock-llm';
    const isStream = Boolean(body.stream);
    const includeUsage = Boolean(body.stream_options && body.stream_options.include_usage);
    const id = 'chatcmpl-' + crypto.randomBytes(8).toString('hex');
    const created = Math.floor(Date.now() / 1000);
    const parts = buildReplyText(config.chunks);

    if (isStream) {
      stats.streamRequests++;
      res.writeHead(200, {
        'Content-Type': 'text/event-stream; charset=utf-8',
        'Cache-Control': 'no-cache, no-transform',
        Connection: 'keep-alive',
      });

      await sleep(jittered(config.ttftMs));
      if (closed) {
        stats.abortedRequests++;
        return;
      }

      // First chunk with assistant role
      const roleChunk = {
        id,
        object: 'chat.completion.chunk',
        created,
        model,
        choices: [{ index: 0, delta: { role: 'assistant', content: '' }, finish_reason: null }],
      };
      res.write(`data: ${JSON.stringify(roleChunk)}\n\n`);

      for (let i = 0; i < parts.length; i++) {
        if (closed) {
          stats.abortedRequests++;
          return;
        }
        const chunk = {
          id,
          object: 'chat.completion.chunk',
          created,
          model,
          choices: [{ index: 0, delta: { content: parts[i] }, finish_reason: null }],
        };
        res.write(`data: ${JSON.stringify(chunk)}\n\n`);
        if (i < parts.length - 1) {
          await sleep(jittered(config.chunkIntervalMs));
        }
      }

      if (closed) {
        stats.abortedRequests++;
        return;
      }

      const stopChunk = {
        id,
        object: 'chat.completion.chunk',
        created,
        model,
        choices: [{ index: 0, delta: {}, finish_reason: 'stop' }],
      };
      res.write(`data: ${JSON.stringify(stopChunk)}\n\n`);

      if (includeUsage) {
        const usageChunk = {
          id,
          object: 'chat.completion.chunk',
          created,
          model,
          choices: [],
          usage: {
            prompt_tokens: 128,
            completion_tokens: parts.length * 4,
            total_tokens: 128 + parts.length * 4,
          },
        };
        res.write(`data: ${JSON.stringify(usageChunk)}\n\n`);
      }

      res.write('data: [DONE]\n\n');
      res.end();
      stats.completedRequests++;
    } else {
      stats.nonStreamRequests++;
      await sleep(jittered(config.ttftMs));
      if (closed) {
        stats.abortedRequests++;
        return;
      }
      const fullContent = parts.join('');
      const payload = {
        id,
        object: 'chat.completion',
        created,
        model,
        choices: [
          {
            index: 0,
            message: { role: 'assistant', content: fullContent },
            finish_reason: 'stop',
          },
        ],
        usage: {
          prompt_tokens: 128,
          completion_tokens: parts.length * 4,
          total_tokens: 128 + parts.length * 4,
        },
      };
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify(payload));
      stats.completedRequests++;
    }
  } catch (err) {
    stats.errors++;
    if (!res.headersSent) {
      res.writeHead(500, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ error: { message: err.message } }));
    } else if (!res.writableEnded) {
      res.end();
    }
  } finally {
    stats.activeRequests = Math.max(0, stats.activeRequests - 1);
  }
}

const server = http.createServer((req, res) => {
  const urlPath = (req.url || '').split('?')[0];

  if (req.method === 'POST' && (urlPath === '/v1/chat/completions' || urlPath === '/chat/completions')) {
    handleChatCompletions(req, res);
    return;
  }

  if (req.method === 'GET' && (urlPath === '/v1/models' || urlPath === '/models')) {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({
      object: 'list',
      data: [{ id: 'mock-llm', object: 'model', owned_by: 'local-loadtest' }],
    }));
    return;
  }

  if (req.method === 'GET' && urlPath === '/_stats') {
    const mem = process.memoryUsage();
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({
      config,
      stats,
      memoryMb: {
        rss: Math.round((mem.rss / 1024 / 1024) * 10) / 10,
        heapUsed: Math.round((mem.heapUsed / 1024 / 1024) * 10) / 10,
      },
    }));
    return;
  }

  if (req.method === 'POST' && urlPath === '/_reset') {
    stats.totalRequests = 0;
    stats.streamRequests = 0;
    stats.nonStreamRequests = 0;
    stats.peakActiveRequests = stats.activeRequests;
    stats.completedRequests = 0;
    stats.abortedRequests = 0;
    stats.errors = 0;
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ ok: true }));
    return;
  }

  res.writeHead(404, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify({ error: 'Not Found', path: urlPath }));
});

server.maxConnections = 20000;
server.keepAliveTimeout = 65000;
server.headersTimeout = 70000;

server.listen(config.port, config.host, () => {
  console.log(
    `[MockLLM] Listening on http://${config.host}:${config.port} ` +
    `(ttft=${config.ttftMs}ms, chunks=${config.chunks}, interval=${config.chunkIntervalMs}ms)`
  );
});
