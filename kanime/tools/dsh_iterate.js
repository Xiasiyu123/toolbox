'use strict';
/*
 * 快速迭代：推送当前工程 → 等最新一次 build-ipa → 失败就打印编译错误行
 * 用法：GITHUB_TOKEN=xxx node tools/dsh_iterate.js
 */
const fs = require('fs');
const path = require('path');
const zp = require(path.resolve(__dirname, '../../../zip.js'));

const TOKEN = process.env.GITHUB_TOKEN || '';
const REPO = process.env.REPO || 'AnimeRepublic';
const ROOT = path.resolve(__dirname, '..');
const API = 'https://api.github.com';
if (!TOKEN) { console.error('缺 GITHUB_TOKEN'); process.exit(1); }

const sleep = ms => new Promise(r => setTimeout(r, ms));
const raceTimeout = (promise, ms) => Promise.race([
  promise,
  new Promise((_, reject) => setTimeout(() => reject(new Error('request timeout ' + ms + 'ms')), ms)),
]);
async function api(p, opts = {}) {
  const tryOnce = async () => {
    const res = await raceTimeout(fetch(API + p, {
      method: opts.method || 'GET',
      headers: {
        Authorization: 'Bearer ' + TOKEN,
        Accept: 'application/vnd.github+json',
        'X-GitHub-Api-Version': '2022-11-28',
        'User-Agent': 'dsh',
        ...(opts.body ? { 'Content-Type': 'application/json' } : {}),
      },
      body: opts.body ? JSON.stringify(opts.body) : undefined,
    }), 15000);
    const t = await res.text();
    let j = null; try { j = t ? JSON.parse(t) : null; } catch (_) {}
    if (!res.ok) {
      const err = new Error(res.status + ' ' + p + ' -> ' + ((j && j.message) || t.slice(0, 200)));
      err.status = res.status;
      throw err;
    }
    return j;
  };

  let lastErr;
  for (let attempt = 0; attempt < 4; attempt++) {
    try {
      return await raceTimeout(tryOnce(), 20000);
    } catch (e) {
      lastErr = e;
      if (e.status && e.status < 500) throw e;   // 4xx 不重试
      await new Promise(r => setTimeout(r, 1200 * (attempt + 1)));
    }
  }
  throw lastErr;
}

function collect(dir, base, acc) {
  for (const name of fs.readdirSync(dir)) {
    if (['build', '.git', 'node_modules'].includes(name)) continue;
    const full = path.join(dir, name), rel = base ? base + '/' + name : name;
    if (fs.statSync(full).isDirectory()) collect(full, rel, acc);
    else acc.push({ path: rel, data: fs.readFileSync(full) });
  }
  return acc;
}

(async () => {
  console.log('==> 1/6 校验 token');
  const me = await api('/user');
  const owner = me.login;
  console.log('==> 2/6 读取仓库');
  const repo = await api('/repos/' + owner + '/' + REPO);
  const branch = repo.default_branch || 'main';
  const ref = await api('/repos/' + owner + '/' + REPO + '/git/ref/heads/' + branch);
  const parent = ref.object.sha;
  const parentCommit = await api('/repos/' + owner + '/' + REPO + '/git/commits/' + parent);

  const files = collect(ROOT, '', []);
  console.log('==> 待上传', files.length, '个文件');
  const tree = [];
  let uploaded = 0;
  for (const f of files) {
    const blob = await api('/repos/' + owner + '/' + REPO + '/git/blobs', {
      method: 'POST', body: { content: f.data.toString('base64'), encoding: 'base64' },
    });
    tree.push({ path: f.path, mode: '100644', type: 'blob', sha: blob.sha });
    uploaded++;
    if (uploaded % 10 === 0) console.log('   已上传', uploaded, '/', files.length);
  }
  const newTree = await api('/repos/' + owner + '/' + REPO + '/git/trees', {
    method: 'POST', body: { base_tree: parentCommit.tree.sha, tree },
  });
  const commit = await api('/repos/' + owner + '/' + REPO + '/git/commits', {
    method: 'POST', body: { message: 'fix: build ' + new Date().toISOString(), tree: newTree.sha, parents: [parent] },
  });
  await api('/repos/' + owner + '/' + REPO + '/git/refs/heads/' + branch, { method: 'PATCH', body: { sha: commit.sha } });
  console.log('==> 推送', files.length, '个文件', commit.sha.slice(0, 8));
  console.log('==> 仓库地址 https://github.com/' + owner + '/' + REPO);

  let run = null;
  for (let i = 0; i < 60; i++) {
    await sleep(8000);
    const runs = await api('/repos/' + owner + '/' + REPO + '/actions/runs?per_page=3');
    run = (runs.workflow_runs || [])[0];
    if (run && run.head_sha === commit.sha && run.status !== 'queued') break;
  }
  if (!run) throw new Error('没等到 run');
  while (run.status !== 'completed') {
    await sleep(12000);
    run = await api('/repos/' + owner + '/' + REPO + '/actions/runs/' + run.id);
    process.stdout.write('   ' + run.status + '\n');
  }
  console.log('==> 结论:', run.conclusion, run.html_url);
  if (run.conclusion === 'success') {
    const arts = await api('/repos/' + owner + '/' + REPO + '/actions/runs/' + run.id + '/artifacts');
    console.log('==> 产物:', (arts.artifacts || []).map(a => a.name + ' (' + a.size_in_bytes + 'B)').join(', '));
    return;
  }
  const lr = await fetch(API + '/repos/' + owner + '/' + REPO + '/actions/runs/' + run.id + '/logs', {
    headers: { Authorization: 'Bearer ' + TOKEN, 'User-Agent': 'dsh' }, redirect: 'manual',
  });
  let buf;
  if (lr.status >= 300 && lr.status < 400) {
    const r2 = await fetch(lr.headers.get('location'));
    buf = Buffer.from(await r2.arrayBuffer());
  } else buf = Buffer.from(await lr.arrayBuffer());
  const es = zp.readZip(buf);
  const seen = new Set();
  for (const e of es) {
    const lines = zp.entryData(buf, e).toString('utf8').split('\n');
    for (const l of lines) {
      const m = l.match(/(error:[^\n]*|\*\* BUILD FAILED \*\*|The following build commands failed:)/);
      if (m) {
        const clean = l.replace(/^\S+Z\s/, '').trim();
        if (!seen.has(clean)) { seen.add(clean); console.log('  ! ' + clean.slice(0, 400)); }
      }
    }
  }
  process.exit(2);
})().catch(e => { console.error('!! ' + e.message); process.exit(1); });
