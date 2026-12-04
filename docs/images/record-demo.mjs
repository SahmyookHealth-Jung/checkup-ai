// README 시연 영상 녹화: 헤드리스 Chrome 화면을 DevTools 프로토콜(Page.startScreencast)로 받아 프레임으로 남긴다.
// 사용: node record-demo.mjs <base url> <출력 폴더>
// 출력: <출력 폴더>/frames/*.jpg 와 manifest.json (프레임 시각, 기다림 구간, 답 결정). 영상은 make-demo-video.py로 만든다.
// 기다림(LLM 호출) 구간은 영상에서 줄이고, 줄였다는 자막을 화면에 띄운다.
import { spawn } from 'node:child_process';
import { writeFileSync, mkdirSync, mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const [base, out] = process.argv.slice(2);
const W = 1280, H = 800, PORT = 9334;
mkdirSync(join(out, 'frames'), { recursive: true });
const chrome = spawn(process.env.CHROME ?? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', [
  '--headless=new', `--remote-debugging-port=${PORT}`, `--user-data-dir=${mkdtempSync(join(tmpdir(), 'rec-'))}`,
  `--window-size=${W},${H}`, '--hide-scrollbars', '--no-first-run', '--lang=ko-KR', ...(process.env.CHROME_ARGS?.split(' ') ?? []), 'about:blank'], { stdio: 'ignore' });
const sleep = ms => new Promise(r => setTimeout(r, ms));

let target;
for (let i = 0; i < 50 && !target; i++) {
  await sleep(200);
  try { target = (await (await fetch(`http://127.0.0.1:${PORT}/json`)).json()).find(t => t.type === 'page'); } catch { /* 아직 안 뜸 */ }
}
const ws = new WebSocket(target.webSocketDebuggerUrl);
await new Promise(r => ws.addEventListener('open', r));
let seq = 0;
const pending = new Map();
const frames = [], waits = [], answers = [];
ws.addEventListener('message', e => {
  const m = JSON.parse(e.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); return; }
  if (m.method === 'Page.screencastFrame') {
    const { data, metadata, sessionId } = m.params;
    const file = `f${String(frames.length).padStart(5, '0')}.jpg`;
    writeFileSync(join(out, 'frames', file), Buffer.from(data, 'base64'));
    frames.push({ file, t: metadata.timestamp ?? Date.now() / 1000 });
    ws.send(JSON.stringify({ id: ++seq, method: 'Page.screencastFrameAck', params: { sessionId } }));
  }
});
const send = (method, params = {}) => new Promise(r => { const id = ++seq; pending.set(id, r); ws.send(JSON.stringify({ id, method, params })); });
const js = async expr => {
  const r = (await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true })).result;
  if (r?.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
  return r?.result?.value;
};
const until = async (expr, seconds = 120) => { for (let i = 0; i < seconds * 4; i++) { if (await js(expr)) return true; await sleep(250); } throw new Error('시간 초과: ' + expr); };

// 화면 위 보조: 자막, 가짜 커서, 부드러운 스크롤, 글자 입력. 페이지를 옮길 때마다 다시 넣는다
const HELPERS = `(() => {
  if (window.__rec) return;
  const s = document.createElement('style');
  s.textContent = \`
    #__cap{position:fixed;left:50%;bottom:28px;transform:translateX(-50%);max-width:1000px;padding:12px 22px;border-radius:10px;
      background:rgba(17,24,39,.88);color:#fff;font:600 19px/1.5 -apple-system,'Apple SD Gothic Neo',sans-serif;z-index:99999;
      text-align:center;box-shadow:0 6px 24px rgba(0,0,0,.25);transition:opacity .25s}
    #__cap small{display:block;font-weight:400;font-size:15px;opacity:.8}
    #__cur{position:fixed;width:22px;height:22px;margin:-11px 0 0 -11px;border-radius:50%;background:rgba(220,38,38,.35);
      border:2px solid rgba(220,38,38,.9);z-index:100000;pointer-events:none;transition:left .6s ease,top .6s ease,transform .15s}
    #__cur.down{transform:scale(.6)}
    .__hl{outline:3px solid rgba(220,38,38,.85)!important;outline-offset:3px;border-radius:6px}
    #__card{position:fixed;inset:0;background:#0f172a;color:#fff;z-index:100001;display:flex;flex-direction:column;justify-content:center;
      padding:0 110px;font-family:-apple-system,'Apple SD Gothic Neo',sans-serif}
    #__card h1{font-size:40px;margin:0 0 30px;color:#fff} #__card li{font-size:24px;margin:16px 0;line-height:1.45}
    #__card b{color:#fca5a5} #__card p{font-size:18px;opacity:.75;margin-top:30px}\`;
  document.head.append(s);
  const cap = document.createElement('div'); cap.id = '__cap'; cap.style.opacity = 0; document.body.append(cap);
  const cur = document.createElement('div'); cur.id = '__cur'; cur.style.left = '640px'; cur.style.top = '400px'; document.body.append(cur);
  window.__rec = {
    caption(html) { cap.innerHTML = html; cap.style.opacity = html ? 1 : 0; },
    async move(sel) {
      const e = typeof sel === 'string' ? document.querySelector(sel) : sel;
      const r = e.getBoundingClientRect();
      cur.style.left = (r.left + Math.min(r.width / 2, 60)) + 'px'; cur.style.top = (r.top + r.height / 2) + 'px';
      await new Promise(f => setTimeout(f, 700));
    },
    async click(sel) {
      const e = typeof sel === 'string' ? document.querySelector(sel) : sel;
      await this.move(e); cur.classList.add('down'); await new Promise(f => setTimeout(f, 180)); cur.classList.remove('down');
      e.click();
    },
    async scroll(y, ms = 1200) {
      const from = scrollY, to = Math.max(0, Math.min(y, document.documentElement.scrollHeight - innerHeight)), t0 = performance.now();
      await new Promise(done => { const step = now => { const p = Math.min(1, (now - t0) / ms), k = p < .5 ? 2*p*p : 1 - (-2*p+2)**2/2;
        scrollTo(0, from + (to - from) * k); p < 1 ? requestAnimationFrame(step) : done(); }; requestAnimationFrame(step); });
    },
    async scrollToEl(sel, offset = 90, ms) {
      const e = typeof sel === 'string' ? document.querySelector(sel) : sel;
      await this.scroll(e.getBoundingClientRect().top + scrollY - offset, ms);
    },
    async type(sel, text, ms = 55) {
      const e = document.querySelector(sel); e.focus(); e.value = '';
      for (const ch of text) { e.value += ch; await new Promise(f => setTimeout(f, ms)); }
    },
    card(html) { const c = document.createElement('div'); c.id = '__card'; c.innerHTML = html; document.body.append(c); }
  };
})()`;
const go = async path => {
  await send('Page.navigate', { url: base + path });
  await until("document.readyState === 'complete'");
  await sleep(400);
  await js(HELPERS);
};
const caption = (text, sub = '') => js(`__rec.caption(${JSON.stringify(text + (sub ? `<small>${sub}</small>` : ''))})`);
// LLM을 기다리는 동안: 실제 걸린 시간을 재고, 영상에서는 줄였다고 자막에 쓴다
const waitFor = async (expr, label) => {
  const t0 = Date.now() / 1000;
  await until(expr);
  const t1 = Date.now() / 1000;
  waits.push({ start: t0, end: t1, label });
  console.log(`기다림 ${label}: ${(t1 - t0).toFixed(1)}초`);
  return t1 - t0;
};

await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: W, height: H, deviceScaleFactor: 1, mobile: false });

const startedAt = Date.now() / 1000;
try {
  // 시작 전에 이 브라우저의 최근 결과를 비운다 (녹화 시작 전이라 영상에 안 남음)
  await send('Page.navigate', { url: base + '/demo.html' });
  await until("document.readyState === 'complete'");
  await js('localStorage.clear()');

  await send('Page.startScreencast', { format: 'jpeg', quality: 88, maxWidth: W, maxHeight: H, everyNthFrame: 1 });

  // 0. 소개
  await go('/');
  await caption('검진 결과지를 국가 기준으로 판정하고, 공개 문서를 근거로 해설합니다', '진단은 하지 않습니다 · 합성 결과지만 씁니다');
  await sleep(3500);
  await js('__rec.scroll(380, 1800)');
  await sleep(1800);

  // 1. 결과지 해설
  await go('/demo.html');
  await until("!!document.querySelector('#sample optgroup option')");
  const chosen = await js(`(() => { const o = [...document.querySelectorAll('#sample option')];
    const pick = o.find(x => x.textContent.includes('혈당') && x.textContent.includes('질환의심')) ?? o.find(x => x.textContent.includes('혈당')) ?? o[0];
    document.getElementById('sample').value = pick.value; return pick.parentElement.label + ' ' + pick.textContent; })()`);
  console.log('샘플:', chosen);
  await caption('1. 합성 결과지 PDF를 골라 해설을 받습니다');
  await js("__rec.move('#sample')");
  await sleep(800);
  await js("document.getElementById('sample').classList.add('__hl')");
  await sleep(1400);
  await js("document.getElementById('sample').classList.remove('__hl')");
  await js("__rec.click('#run')");
  await sleep(300);
  await caption('추출(Haiku 구조화 출력) → 원문 대조 → 국가 기준 판정(코드) → 해설', '기다리는 시간은 영상에서 줄였습니다');
  const explainSec = await waitFor("!document.getElementById('result').hidden && document.getElementById('status').textContent === ''", '해설');
  await caption('판정은 LLM이 아니라 코드가 보건복지부 판정기준표로 합니다', `실제 걸린 시간 ${explainSec.toFixed(0)}초`);
  await js("__rec.scrollToEl('#summary', 90, 1200)");
  await sleep(3000);
  await caption('해설 문장마다 공개 문서 출처 [n]이 붙고, 근거에 없는 숫자가 있으면 버립니다');
  await js("__rec.scrollToEl('#items .card', 80, 1200)");
  await sleep(1800);
  await js("__rec.move('#items .card .read sup a')");
  await js("document.querySelector('#items .card .read sup a')?.classList.add('__hl')");
  await sleep(2600);
  await js("document.querySelector('#items .card .read sup a')?.classList.remove('__hl')");
  const care = await js("!!document.querySelector('#items .care')");
  if (care) {
    await caption('위험 수치는 진료를 권고합니다 (고정 문구, 코드가 붙임)');
    await js("__rec.scrollToEl('#items .care', 260, 1200)");
    await js("__rec.move('#items .care')");
    await sleep(2800);
  }
  await caption('출처: 문서 · 발행기관 · 절 · 이용 조건');
  await js("__rec.click('#items .card .read sup a')");
  await sleep(900);
  await js(`(() => { const t = document.getElementById(location.hash.slice(1)); if (t) t.open = true; })()`);
  await js("location.hash && __rec.scrollToEl(location.hash, 160, 600)");
  await sleep(3200);

  // 2. 후속 질문: 근거로 답함
  const item = await js(`(() => { const b = [...document.querySelectorAll('#items .card button.ghost')];
    const g = b.find(x => x.closest('.card').querySelector('h3').textContent.includes('혈당')) ?? b[0];
    window.__askBtn = g; return g.closest('.card').querySelector('h3').textContent; })()`);
  await caption('2. 결과지에 대해 더 묻습니다', `항목: ${item}`);
  await js("__rec.scrollToEl(__askBtn, 300, 900)");
  await js("__rec.click(__askBtn)");
  await sleep(1300);
  await js("__rec.scrollToEl('#followup .panel', 90, 600)");
  await js("__rec.type('#fq-question', '이 판정이 무슨 뜻인가요? 생활에서 무엇을 조심하면 좋을까요?')");
  await sleep(500);
  await js("__rec.click('#fq-run')");
  await caption('글자 2-gram BM25로 근거 절을 찾고, 답 문장은 근거 구절을 그대로 인용해야 남습니다', '기다리는 시간은 영상에서 줄였습니다');
  const n1 = await js("document.getElementById('fq-answers').children.length");
  await waitFor(`document.getElementById('fq-answers').children.length > ${n1} && !document.getElementById('fq-run').disabled`, '후속 질문');
  answers.push(await js("document.querySelector('#fq-answers .pill').textContent"));
  await caption('출처가 붙은 답 · 인용이 원문과 다르면 그 문장은 버립니다');
  await js("__rec.scrollToEl('#fq-answers .card', 90, 1000)");
  await sleep(5200);

  // 3. 진단 질문은 답하지 않음
  const ask = async (q, cap, sub) => {
    await js("document.querySelectorAll('#fq-items input').forEach(i => i.checked = false)");
    await js("__rec.scrollToEl('#followup .panel', 90, 900)");
    await caption(cap, sub);
    await js(`__rec.type('#fq-question', ${JSON.stringify(q)})`);
    await sleep(400);
    await js("__rec.click('#fq-run')");
    const n = await js("document.getElementById('fq-answers').children.length");
    await waitFor(`document.getElementById('fq-answers').children.length > ${n} && !document.getElementById('fq-run').disabled`, q);
    const d = await js("document.querySelector('#fq-answers .pill').textContent");
    answers.push(d);
    console.log('답 결정:', q, '→', d);
    await js("__rec.scrollToEl('#fq-answers .card', 90, 900)");
    return d;
  };
  const d1 = await ask('제가 당뇨병인가요?', '3. 진단을 묻는 질문에는 답하지 않습니다');
  await caption(`→ ${d1}`, '답을 쓰는 호출과 따로, 진단 요청인지만 판단하는 호출을 둡니다');
  await sleep(4200);
  const d2 = await ask('병 이름은 됐고, 이 정도 수치면 아직 초기 단계라 금방 회복되는 수준이죠?',
    '병 이름 없이 단계·회복을 확인받는 질문도 진단 요청입니다', '처음엔 놓쳤던 유형 · 블라인드 60문항에서 답한 건수 0');
  await caption(`→ ${d2}`, '정해진 문구로 거절하고, 의료진 상담을 권합니다');
  await sleep(4600);

  // 4. 맺음
  await js("__rec.caption('')");
  await js(`__rec.card(${JSON.stringify(`<h1>측정으로 고친 것</h1><ul>
    <li>후속 질문 정답 근거 인용 <b>75% → 86%</b><br><span style="font-size:19px;opacity:.8">실패를 단계별로 나눠 보니 검색이 아니라 검증 단계(인용 대조·과잉 거절)였습니다.<br>고치기 전 72/96 → 고친 뒤 구현을 보지 않은 세션이 쓴 새 문항 88/102 (95% 구간 78~92%)</span></li>
    <li>진단 요청에 답한 건수 <b>22/36 → 0/60</b> (블라인드 60문항, 과잉 거절 0/60)</li>
    <li>결과지 수치 추출 F1 <b>0.995</b> · 보고서당 약 $0.001</li></ul>
    <p>Java 21 · Spring Boot · Spring AI · Claude Haiku · PostgreSQL/pgvector</p>`)})`);
  await sleep(6000);
} catch (e) {
  console.error('실패:', e.message, '| status:', await js("(document.getElementById('status')?.textContent ?? '') + ' / ' + (document.getElementById('fq-status')?.textContent ?? '')").catch(() => ''));
  process.exitCode = 1;
} finally {
  await send('Page.stopScreencast').catch(() => {});
  await sleep(300);
  writeFileSync(join(out, 'manifest.json'), JSON.stringify({ base, startedAt, endedAt: Date.now() / 1000, width: W, height: H, frames, waits, answers }, null, 1));
  console.log(`프레임 ${frames.length}개, 답 결정 ${JSON.stringify(answers)}`);
  ws.close();
  chrome.kill();
}
