#!/usr/bin/env node
/**
 * mimo-v2.5-tts-voiceclone 调用方案基准测试。
 *
 * 目标：找出「不触发 429 的最大并发 / 最小安全间隔」与「最大稳定吞吐」。
 *
 * 用法（Key 必须走环境变量，绝不写入文件）：
 *   $env:MIMO_API_KEY="sk-..."   # PowerShell
 *   node scripts/bench_voiceclone.mjs <phase> [--level N] [--gap MS]
 *
 * phases:
 *   warmup      串行 4 次，验证连通/Key/请求格式，摸底延迟
 *   concurrency 并发阶梯 C=1/2/3/4/6，每档若干波，统计 429 率与波吞吐
 *   interval    串行间隔阶梯 gap=0/300/600/1000/2000ms，每档 5 次
 *   sustained   闭环持续负载：N 个 worker 拉满 40 次，测可持续吞吐
 *   summary     汇总 results.jsonl 打印报表（每个 phase 结束也会自动打印）
 *
 * 结果追加写入 scripts/bench_results/results.jsonl（已 gitignore）。
 * 每条请求只记录状态/耗时/音频时长，绝不落 Key。
 */
import { readFileSync, appendFileSync, mkdirSync, existsSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const RESULT_DIR = path.join(ROOT, 'scripts', 'bench_results');
const RESULTS = path.join(RESULT_DIR, 'results.jsonl');
const DEFAULT_VOICE_FILE = path.join(ROOT, 'app', 'src', 'main', 'assets', 'yujie_lazy.mp3');

const API_URL = 'https://api.xiaomimimo.com/v1/chat/completions';
const MODEL = 'mimo-v2.5-tts-voiceclone';
const API_KEY = process.env.MIMO_API_KEY;
const TIMEOUT_MS = 120_000;

/** 请求间固定间隔（并发波之间） */
const WAVE_GAP_MS = 3_000;
/** 观察到 429 后的冷却（给速率窗口喘息） */
const COOLDOWN_429_MS = 30_000;
/** 阶段启动前的固定冷却 */
const PHASE_START_COOLDOWN_MS = 10_000;

/** 与生产文本长度相近（约 70-100 字）的中性段落池，轮换避免服务端缓存/去重 */
const TEXTS = [
  '夜已经深了，城市还在呼吸。窗外的风轻轻拂过树叶，发出沙沙的声响。远处的灯光渐渐暗淡下来，只剩下几盏路灯还在坚守岗位，为晚归的人照亮回家的路。',
  '清晨的公园里，几位老人正在缓慢地打着太极。他们的动作行云流水，一招一式都透着多年的功底。旁边的长椅上坐着一个年轻人，安静地看着这一切，手里捧着一杯还冒着热气的咖啡。',
  '这本书的第三章详细描述了主人公的童年生活。作者用细腻的笔触还原了那个年代的市井气息，从巷口的叫卖声到院子里的蝉鸣，每一个细节都让人仿佛身临其境，回味无穷。',
  '会议结束后，他独自留在办公室里整理思路。白板上还留着刚才讨论的要点，他拿起笔，在右下角补上了三个字：下一步。窗外的天色已经暗了下来，但他觉得心里反而亮堂了不少。',
  '数据显示，今年前三季度的销量稳步增长，其中线上渠道的贡献率首次超过了百分之五十。分析师认为，这一变化与消费者购物习惯的转变密切相关，未来仍有进一步提升的空间。',
  '她把信纸小心翼翼地折好，放进抽屉最深处。那是一封永远不会寄出的信，写满了这些年未曾说出口的话。关上抽屉的时候，她长长地舒了一口气，像是卸下了一个沉重的包袱。',
  '厨房里飘来阵阵香味，砂锅里的排骨汤已经炖了两个小时。她掀开锅盖，用汤勺轻轻搅动，撒上一把翠绿的葱花，又尝了尝咸淡，满意地点了点头，这才转身去叫家人吃饭。',
  '这座桥建成通车已有三十年，是两岸居民往来的重要通道。近年来随着车流量不断增加，桥梁的维修养护工作也愈发重要。相关部门表示，年内将完成全面检测并制定加固方案。',
  '科学家在最新一期期刊上发表论文称，他们通过对深海沉积物的分析，发现了某种微生物的化石痕迹。这一发现为研究早期生命演化提供了新的线索，也引发了学界的广泛讨论。',
  '比赛进行到最后一分钟，比分依然胶着。替补席上的队员全都站了起来，紧紧盯着场上的每一个动作。随着终场哨声响起，观众席上爆发出雷鸣般的欢呼，队员们相拥而泣。',
];

// ---------------------------------------------------------------- 工具

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const now = () => Date.now();

function log(msg) {
  console.log(`[${new Date().toISOString().slice(11, 19)}] ${msg}`);
}

function appendResult(rec) {
  appendFileSync(RESULTS, JSON.stringify(rec) + '\n');
}

function parseArgs(argv) {
  const args = { phase: 'summary', level: 2, levelSet: false, gap: 0, voice: DEFAULT_VOICE_FILE };
  const rest = argv.slice(2);
  if (rest.length > 0 && !rest[0].startsWith('--')) args.phase = rest[0];
  for (let i = 0; i < rest.length; i++) {
    if (rest[i] === '--level') { args.level = parseInt(rest[++i], 10); args.levelSet = true; }
    if (rest[i] === '--gap') args.gap = parseInt(rest[++i], 10);
    if (rest[i] === '--voice') args.voice = path.resolve(rest[++i]);
  }
  return args;
}

/** 解析 WAV 时长（毫秒），与 MiMoApiClient.wavDurationMs 同逻辑 */
function wavDurationMs(buf) {
  if (buf.length < 44) return -1;
  if (buf.toString('ascii', 0, 4) !== 'RIFF' || buf.toString('ascii', 8, 12) !== 'WAVE') return -1;
  let pos = 12, byteRate = -1, dataSize = -1, dataStart = -1;
  while (pos + 8 <= buf.length) {
    const id = buf.toString('ascii', pos, pos + 4);
    const size = buf.readUInt32LE(pos + 4);
    if (size > 0x7fffffff) break;
    const body = pos + 8;
    if (id === 'fmt ' && size >= 16 && body + 16 <= buf.length) byteRate = buf.readUInt32LE(body + 8);
    else if (id === 'data') { dataSize = size; dataStart = body; break; }
    pos = body + size + (size & 1);
  }
  if (byteRate <= 0 || dataSize <= 0 || dataStart < 0) return -1;
  const usable = Math.min(dataSize, buf.length - dataStart);
  if (usable <= 0) return -1;
  return Math.floor((usable * 1000) / byteRate);
}

function percentile(sorted, p) {
  if (sorted.length === 0) return 0;
  const idx = Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1);
  return sorted[Math.max(0, idx)];
}

// ---------------------------------------------------------------- 请求

let voiceDataUri = null;
let voiceFileLoaded = null;

function loadVoice(voiceFile) {
  if (voiceDataUri && voiceFileLoaded === voiceFile) return voiceDataUri;
  const bytes = readFileSync(voiceFile);
  const head = bytes.toString('ascii', 0, 4);
  // 文档要求 MIME 与真实格式一致；样本常见「扩展名 .mp3 实为 RIFF/WAVE」，必须按文件头判定
  const mime = head === 'RIFF' ? 'audio/wav' : 'audio/mpeg';
  voiceDataUri = `data:${mime};base64,${bytes.toString('base64')}`;
  voiceFileLoaded = voiceFile;
  return voiceDataUri;
}

function buildBody(text, voiceFile) {
  return JSON.stringify({
    model: MODEL,
    messages: [
      { role: 'user', content: '' },
      { role: 'assistant', content: text },
    ],
    audio: { format: 'wav', voice: loadVoice(voiceFile) },
    stream: false,
  });
}

let reqCounter = 0;

/** 当前运行使用的克隆样本路径（main 里由 --voice 初始化） */
let currentVoiceFile = DEFAULT_VOICE_FILE;

/**
 * 发起一次请求，永不抛异常，返回记录并落盘。
 * @param meta {phase, level?, gap?, wave?}
 */
async function runRequest(meta) {
  const idx = reqCounter++;
  const body = buildBody(TEXTS[idx % TEXTS.length], currentVoiceFile);
  const rec = { type: 'req', seq: idx, t0: now(), voice: path.basename(currentVoiceFile), ...meta };
  const t0 = now();
  try {
    const resp = await fetch(API_URL, {
      method: 'POST',
      headers: {
        'api-key': API_KEY,
        Authorization: `Bearer ${API_KEY}`,
        'Content-Type': 'application/json',
      },
      body,
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    rec.status = resp.status;
    rec.retryAfter = resp.headers.get('retry-after');
    const text = await resp.text();
    rec.elapsed = now() - t0;
    if (resp.ok) {
      let audioB64 = null;
      try {
        const json = JSON.parse(text);
        audioB64 = json?.choices?.[0]?.message?.audio?.data ?? null;
      } catch { /* 非 JSON，走下方失败分支 */ }
      if (audioB64) {
        const bytes = Buffer.from(audioB64, 'base64');
        rec.audioMs = wavDurationMs(bytes);
        rec.audioBytes = bytes.length;
        rec.ok = bytes.length > 0;
      } else {
        rec.ok = false;
        rec.errBody = text.slice(0, 300);
      }
    } else {
      rec.ok = false;
      rec.errBody = text.slice(0, 300);
    }
  } catch (e) {
    rec.elapsed = now() - t0;
    rec.ok = false;
    rec.err = String(e?.message || e);
  }
  appendResult(rec);
  const audio = rec.audioMs ? ` audio=${(rec.audioMs / 1000).toFixed(1)}s` : '';
  const extra = rec.err || rec.errBody ? ` ${String(rec.err || rec.errBody).slice(0, 120)}` : '';
  log(`${meta.phase}${meta.level ? ` C=${meta.level}` : ''}${meta.gap != null ? ` gap=${meta.gap}ms` : ''}${meta.wave != null ? ` wave=${meta.wave}` : ''} seq=${idx} → ${rec.status} ${rec.ok ? 'OK' : 'FAIL'} ${rec.elapsed}ms${audio}${extra}`);
  return rec;
}

// ---------------------------------------------------------------- 各阶段

async function phaseWarmup() {
  log('=== warmup：串行 4 次 ===');
  let bad = 0;
  for (let i = 0; i < 4; i++) {
    const r = await runRequest({ phase: 'warmup' });
    if (!r.ok) bad++;
    await sleep(1_000);
  }
  if (bad === 4) {
    log('warmup 全部失败，终止（检查 Key / 网络 / 请求格式）');
    process.exit(1);
  }
  if (bad > 0) log(`warmup 有 ${bad} 次失败，继续但需留意`);
}

async function phaseConcurrency(onlyLevel = 0) {
  log(`=== concurrency：并发阶梯 ${onlyLevel ? `仅 C=${onlyLevel}` : 'C=1/2/3/4/6'} ===`);
  const allLevels = [
    { c: 1, waves: 6 },
    { c: 2, waves: 3 },
    { c: 3, waves: 3 },
    { c: 4, waves: 3 },
    { c: 6, waves: 3 },
  ];
  const levels = onlyLevel
    ? allLevels.filter((l) => l.c === onlyLevel).map((l) => ({ c: l.c, waves: 2 }))
    : allLevels;
  if (levels.length === 0) { log(`无并发档 C=${onlyLevel}`); return; }
  for (const { c, waves } of levels) {
    for (let w = 1; w <= waves; w++) {
      const waveStart = now();
      const recs = await Promise.all(
        Array.from({ length: c }, () => runRequest({ phase: 'concurrency', level: c, wave: w })),
      );
      const wall = now() - waveStart;
      const ok = recs.filter((r) => r.ok).length;
      const n429 = recs.filter((r) => r.status === 429).length;
      const audioSec = recs.reduce((s, r) => s + (r.audioMs || 0), 0) / 1000;
      const waveRec = { type: 'wave', phase: 'concurrency', level: c, wave: w, wallMs: wall, n: c, ok, n429, audioSec, t0: waveStart };
      appendResult(waveRec);
      log(`  → 波汇总 C=${c} wave=${w}: ${ok}/${c} 成功, 429=${n429}, wall=${(wall / 1000).toFixed(1)}s, 音频=${audioSec.toFixed(1)}s`);
      if (n429 > 0) {
        log(`  冷却 ${COOLDOWN_429_MS / 1000}s（波内出现 429）`);
        await sleep(COOLDOWN_429_MS);
      } else {
        await sleep(WAVE_GAP_MS);
      }
    }
  }
}

async function phaseInterval() {
  log('=== interval：串行间隔阶梯 gap=0/300/600/1000/2000ms ===');
  const gaps = [0, 300, 600, 1000, 2000];
  for (const gap of gaps) {
    let n429 = 0, ok = 0;
    for (let i = 0; i < 5; i++) {
      const r = await runRequest({ phase: 'interval', gap });
      if (r.status === 429) n429++;
      if (r.ok) ok++;
      await sleep(gap);
    }
    const rec = { type: 'group', phase: 'interval', gap, n: 5, ok, n429, t0: now() };
    appendResult(rec);
    log(`  → 间隔汇总 gap=${gap}ms: ${ok}/5 成功, 429=${n429}`);
    if (n429 > 0) {
      log(`  冷却 ${COOLDOWN_429_MS / 1000}s`);
      await sleep(COOLDOWN_429_MS);
    }
  }
}

async function phaseSustained(level) {
  const total = 40;
  log(`=== sustained：闭环持续负载 C=${level}，共 ${total} 次 ===`);
  let issued = 0;
  let ok = 0, n429 = 0;
  const latencies = [];
  const t0 = now();
  const worker = async () => {
    while (issued < total) {
      const i = issued++;
      const r = await runRequest({ phase: 'sustained', level });
      latencies.push(r.elapsed);
      if (r.ok) ok++;
      if (r.status === 429) n429++;
      // C=1 时不加固定间隔：测「无间隔持续串行」的极限吞吐与配额窗口
      if (issued < total && level > 1) await sleep(WAVE_GAP_MS);
      if (r.status === 429) await sleep(COOLDOWN_429_MS);
    }
  };
  await Promise.all(Array.from({ length: level }, worker));
  const wall = now() - t0;
  const audioSec = 0; // sustained 逐条记录已含 audioMs，报表从明细聚合
  const rec = { type: 'sustained', phase: 'sustained', level, n: total, ok, n429, wallMs: wall, t0 };
  appendResult(rec);
  latencies.sort((a, b) => a - b);
  log(`  → 持续汇总 C=${level}: ${ok}/${total} 成功, 429=${n429}, wall=${(wall / 1000).toFixed(1)}s`);
  log(`  → 吞吐: ${((ok / wall) * 60000).toFixed(1)} req/min, p50=${percentile(latencies, 50)}ms p90=${percentile(latencies, 90)}ms`);
}

// ---------------------------------------------------------------- 报表

function loadRecords() {
  if (!existsSync(RESULTS)) return [];
  const lines = readFileSync(RESULTS, 'utf8').split('\n');
  const recs = [];
  for (const line of lines) {
    if (!line.trim()) continue;
    try { recs.push(JSON.parse(line)); } catch { /* 跳过损坏行 */ }
  }
  return recs;
}

function summary() {
  const recs = loadRecords();
  const reqs = recs.filter((r) => r.type === 'req');
  if (reqs.length === 0) { log('无结果'); return; }

  console.log('\n================ 汇总报表 ================');

  const byPhase = new Map();
  for (const r of reqs) {
    const scene = r.phase === 'concurrency' ? `C=${r.level}`
      : r.phase === 'interval' ? `gap=${r.gap}ms`
        : r.phase === 'sustained' ? `sustained C=${r.level}`
          : r.phase;
    const key = r.voice ? `${scene} @${r.voice}` : scene;
    if (!byPhase.has(key)) byPhase.set(key, []);
    byPhase.get(key).push(r);
  }

  const header = `${'场景'.padEnd(34)} ${'n'.padStart(4)} ${'成功'.padStart(4)} ${'429'.padStart(4)} ${'其他错'.padStart(5)} ${'p50(s)'.padStart(8)} ${'p90(s)'.padStart(8)} ${'max(s)'.padStart(8)} ${'音频(s)'.padStart(8)}`;
  console.log(header);
  console.log('-'.repeat(header.length));

  for (const [key, list] of byPhase) {
    const ok = list.filter((r) => r.ok).length;
    const n429 = list.filter((r) => r.status === 429).length;
    const other = list.length - ok - n429;
    const lat = list.map((r) => r.elapsed).sort((a, b) => a - b);
    const audioSec = list.reduce((s, r) => s + (r.audioMs || 0), 0) / 1000;
    const f = (v) => (v / 1000).toFixed(1);
    console.log(
      `${key.padEnd(34)} ${String(list.length).padStart(4)} ${String(ok).padStart(4)} ${String(n429).padStart(4)} ${String(other).padStart(5)} ` +
      `${f(percentile(lat, 50)).padStart(8)} ${f(percentile(lat, 90)).padStart(8)} ${f(lat[lat.length - 1]).padStart(8)} ${audioSec.toFixed(1).padStart(8)}`,
    );
  }

  // 波吞吐（并发档）
  const waves = recs.filter((r) => r.type === 'wave');
  if (waves.length) {
    console.log('\n--- 并发波吞吐（req/min = 波内成功数 ÷ 波耗时；音频 s/min = 波音频秒 ÷ 波耗时）---');
    const byLevel = new Map();
    for (const w of waves) {
      if (!byLevel.has(w.level)) byLevel.set(w.level, []);
      byLevel.get(w.level).push(w);
    }
    for (const [level, list] of [...byLevel.entries()].sort((a, b) => a[0] - b[0])) {
      const wall = list.reduce((s, w) => s + w.wallMs, 0);
      const okSum = list.reduce((s, w) => s + w.ok, 0);
      const audioSum = list.reduce((s, w) => s + w.audioSec, 0);
      const min = wall / 60000;
      console.log(`C=${level}: ${list.length} 波, 成功 ${okSum}, req/min=${(okSum / min).toFixed(1)}, 音频秒/min=${(audioSum / min).toFixed(1)}`);
    }
  }

  // sustained 汇总
  const sus = recs.filter((r) => r.type === 'sustained');
  for (const s of sus) {
    const min = s.wallMs / 60000;
    console.log(`\n--- sustained C=${s.level}: ${s.ok}/${s.n} 成功, 429=${s.n429}, ${(s.wallMs / 1000).toFixed(0)}s, req/min=${(s.ok / min).toFixed(1)}`);
  }

  // interval 组汇总
  const groups = recs.filter((r) => r.type === 'group');
  if (groups.length) {
    console.log('\n--- 串行间隔组 ---');
    for (const g of groups) console.log(`gap=${g.gap}ms: ${g.ok}/${g.n} 成功, 429=${g.n429}`);
  }
  console.log('==========================================\n');
}

// ---------------------------------------------------------------- main

async function main() {
  const { phase, level, levelSet, gap, voice } = parseArgs(process.argv);

  if (phase === 'summary') { summary(); return; }

  if (!API_KEY) {
    console.error('缺少环境变量 MIMO_API_KEY');
    process.exit(1);
  }
  if (!existsSync(voice)) {
    console.error(`找不到克隆样本: ${voice}`);
    process.exit(1);
  }
  currentVoiceFile = voice;
  mkdirSync(RESULT_DIR, { recursive: true });
  log(`克隆样本: ${voice}`);

  // 阶段启动冷却：清空上一阶段可能残留的速率窗口（warmup 除外，冷启动本身已够慢）
  if (phase !== 'warmup') {
    log(`阶段启动冷却 ${PHASE_START_COOLDOWN_MS / 1000}s...`);
    await sleep(PHASE_START_COOLDOWN_MS);
  }

  switch (phase) {
    case 'warmup': await phaseWarmup(); break;
    case 'concurrency': await phaseConcurrency(levelSet ? level : 0); break;
    case 'interval': await phaseInterval(); break;
    case 'sustained': await phaseSustained(level); break;
    default:
      console.error(`未知 phase: ${phase}`);
      process.exit(1);
  }
  summary();
}

main().catch((e) => { console.error(e); process.exit(1); });
