'use strict';
// 把整个工程打包成一个 zip，方便从手机导到电脑
const fs = require('fs');
const path = require('path');
const zp = require(path.resolve(__dirname, '../../../zip.js'));

const root = path.resolve(__dirname, '..');          // .../AnimeRepublic
const outFile = path.resolve(root, '..', 'AnimeRepublic-kit.zip');

function walk(dir, base, acc) {
  for (const name of fs.readdirSync(dir)) {
    if (name === 'build' || name === '.git' || name === 'node_modules') continue;
    const full = path.join(dir, name);
    const rel = base ? base + '/' + name : name;
    const st = fs.statSync(full);
    if (st.isDirectory()) walk(full, rel, acc);
    else acc.push({ name: rel, data: fs.readFileSync(full) });
  }
  return acc;
}

const entries = walk(root, 'AnimeRepublic', []);
const zip = zp.buildZip(entries);
fs.writeFileSync(outFile, zip);
console.log('files:', entries.length);
console.log('wrote', outFile, (zip.length / 1024).toFixed(1) + ' KB');
