const $ = (id) => document.getElementById(id);
const log = (text) => { $('log').textContent += text + '\n'; $('log').scrollTop = 1e9; };
const state = (text, bad = false) => { $('state').textContent = text; $('state').className = bad ? 'bad' : 'quiet'; };

let results = '';
const worker = new Worker('worker.mjs', { type: 'module' });

worker.onmessage = ({ data }) => {
  if (data.type === 'ready') { $('run').disabled = false; state('Ready.'); }
  else if (data.type === 'log') log(data.text);
  else if (data.type === 'error') { state(data.text, true); log(data.text); $('run').disabled = false; }
  else if (data.type === 'done') {
    results = `${data.report}\n${data.copy}\n`;
    log(data.copy);
    showTable(data.report);
    state(`Done in ${data.seconds.toFixed(1)} s.`);
    $('run').disabled = false;
    $('copy').disabled = false;
  }
};
worker.onerror = (e) => { state(`The worker failed: ${e.message}`, true); };

if (typeof WebAssembly !== 'object') state('This browser has no WebAssembly.', true);

function showTable(report) {
  const rows = report.split('\n').filter((l) => l.split('|').length === 5);
  const [head, ...body] = rows.map((l) => l.split('|').map((c) => c.trim()));
  const cell = (tag, c) => `<${tag}>${c.replace(/[<&]/g, (ch) => ch === '<' ? '&lt;' : '&amp;')}</${tag}>`;
  $('table').innerHTML = `<table><tr>${head.map((c) => cell('th', c)).join('')}</tr>` +
    body.map((r) => `<tr>${r.map((c) => cell('td', c)).join('')}</tr>`).join('') + '</table>';
  const checks = report.split('\n').filter((l) => l.startsWith('  ')).join('\n');
  log(`\n${report.split('\n')[0]}\n${checks}`);
}

$('run').onclick = () => {
  $('run').disabled = true;
  $('copy').disabled = true;
  $('table').innerHTML = '';
  state('Running… (the page stays responsive; the work is in a worker)');
  worker.postMessage({ cmd: 'run', frames: +$('frames').value, rounds: +$('rounds').value });
};

$('copy').onclick = async () => {
  await navigator.clipboard.writeText(results || $('log').textContent);
  state('Copied.');
};
