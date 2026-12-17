'use strict';
// 从最近一次成功的 build-ipa 下载产物，解出 .ipa
const fs = require('fs');
const path = require('path');
const zp = require(path.resolve(__dirname, '../../../zip.js'));
const TOKEN = process.env.GITHUB_TOKEN || '';
const REPO = process.env.REPO || 'AnimeRepublic';
const WORKFLOW = process.env.WORKFLOW || 'build-anime';
const ARTIFACT_KEY = process.env.ARTIFACT_KEY || 'AnimeRepublic';
const OUT_NAME = process.env.OUT_NAME || 'AnimeRepublic-unsigned.ipa';
const API = 'https://api.github.com';

(async () => {
  const me = await (await fetch(API + '/user', { headers: { Authorization: 'Bearer ' + TOKEN, 'User-Agent': 'dsh' } })).json();
  const base = '/repos/' + me.login + '/' + REPO;
  const runs = await (await fetch(API + base + '/actions/runs?per_page=10', {
    headers: { Authorization: 'Bearer ' + TOKEN, 'User-Agent': 'dsh' },
  })).json();
  const run = (runs.workflow_runs || []).find(r => r.conclusion === 'success' && (r.name === WORKFLOW || r.path.includes(WORKFLOW)));
  if (!run) throw new Error('没有成功的 run');
  console.log('==> run', run.id, run.head_sha.slice(0, 8), run.created_at);

  const arts = await (await fetch(API + base + '/actions/runs/' + run.id + '/artifacts', {
    headers: { Authorization: 'Bearer ' + TOKEN, 'User-Agent': 'dsh' },
  })).json();
  const art = (arts.artifacts || []).find(a => a.name.includes(ARTIFACT_KEY));
  if (!art) throw new Error('没有产物');
  console.log('==> artifact', art.name, (art.size_in_bytes / 1024).toFixed(0) + ' KB');

  const dl = await fetch(art.archive_download_url, {
    headers: { Authorization: 'Bearer ' + TOKEN, 'User-Agent': 'dsh' }, redirect: 'manual',
  });
  let buf;
  if (dl.status >= 300 && dl.status < 400) {
    const r2 = await fetch(dl.headers.get('location'));
    buf = Buffer.from(await r2.arrayBuffer());
  } else buf = Buffer.from(await dl.arrayBuffer());

  const es = zp.readZip(buf);
  const ipaEntry = es.find(e => e.name.endsWith('.ipa'));
  if (!ipaEntry) throw new Error('压缩包里没有 .ipa');
  const out = path.resolve(__dirname, '..', '..', OUT_NAME);
  fs.writeFileSync(out, zp.entryData(buf, ipaEntry));
  console.log('==> 写入', out, (fs.statSync(out).size / 1024).toFixed(0) + ' KB');

  // 顺手校验 ipa 结构
  const ipaBuf = fs.readFileSync(out);
  const inner = zp.readZip(ipaBuf);
  const appFiles = inner.filter(e => e.name.includes('.app/'));
  console.log('==> ipa 内条目', inner.length, '个，示例:');
  inner.slice(0, 12).forEach(e => console.log('   ' + String(e.size).padStart(8) + '  ' + e.name));
})().catch(e => { console.error('!! ' + e.message); process.exit(1); });
