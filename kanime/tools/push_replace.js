'use strict';
// 首次推送：用完整树替换（不带 base_tree，清掉仓库里旧的多余文件）
const fs = require('fs');
const path = require('path');
const TOKEN = process.env.GITHUB_TOKEN || '';
const REPO = process.env.REPO || 'AnimeRepublic';
const ROOT = path.resolve(__dirname, '..');
const API = 'https://api.github.com';
if (!TOKEN) { console.error('缺 GITHUB_TOKEN'); process.exit(1); }
const sleep = ms => new Promise(r => setTimeout(r, ms));
const race = (p, ms) => Promise.race([p, new Promise((_, rej) => setTimeout(() => rej(new Error('timeout ' + ms)), ms))]);
async function api(p, opts = {}) {
  const res = await race(fetch(API + p, {
    method: opts.method || 'GET',
    headers: { Authorization: 'Bearer ' + TOKEN, Accept: 'application/vnd.github+json', 'User-Agent': 'dsh', ...(opts.body ? { 'Content-Type': 'application/json' } : {}) },
    body: opts.body ? JSON.stringify(opts.body) : undefined,
  }), 20000);
  const t = await res.text();
  let j = null; try { j = JSON.parse(t); } catch (_) {}
  if (!res.ok) throw new Error(res.status + ' ' + p + ' -> ' + ((j && j.message) || t.slice(0, 200)));
  return j;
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
  const me = await api('/user');
  const owner = me.login;
  const repo = await api('/repos/' + owner + '/' + REPO);
  const branch = repo.default_branch || 'main';
  const ref = await api('/repos/' + owner + '/' + REPO + '/git/ref/heads/' + branch);
  const parent = ref.object.sha;
  const files = collect(ROOT, '', []);
  console.log('==> 待上传', files.length, '个文件');
  const tree = [];
  for (const f of files) {
    const blob = await api('/repos/' + owner + '/' + REPO + '/git/blobs', { method: 'POST', body: { content: f.data.toString('base64'), encoding: 'base64' } });
    tree.push({ path: f.path, mode: '100644', type: 'blob', sha: blob.sha });
  }
  const newTree = await api('/repos/' + owner + '/' + REPO + '/git/trees', { method: 'POST', body: { tree } });
  const commit = await api('/repos/' + owner + '/' + REPO + '/git/commits', { method: 'POST', body: { message: 'feat: 动漫共和国 v1.0.0 — 分类/搜索/多线路画质/播放器/收藏/历史', tree: newTree.sha, parents: [parent] } });
  await api('/repos/' + owner + '/' + REPO + '/git/refs/heads/' + branch, { method: 'PATCH', body: { sha: commit.sha } });
  console.log('==> 推送完整树', commit.sha.slice(0, 8), 'files', tree.length);
  process.exit(0);
})().catch(e => { console.error('!!', e.message); process.exit(1); });
