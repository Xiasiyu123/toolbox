'use strict';
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');

const S = 1024;
const buf = Buffer.alloc(S * S * 4);

function set(x, y, r, g, b, a = 255) {
  if (x < 0 || y < 0 || x >= S || y >= S) return;
  const i = (y * S + x) * 4;
  buf[i] = r; buf[i + 1] = g; buf[i + 2] = b; buf[i + 3] = a;
}
function mix(c1, c2, t) { return Math.round(c1 + (c2 - c1) * t); }

// 背景：对角蓝 → 紫渐变
for (let y = 0; y < S; y++) {
  for (let x = 0; x < S; x++) {
    const t = (x + y) / (2 * S);
    const r = mix(18, 96, t), g = mix(86, 58, t), b = mix(230, 220, t);
    set(x, y, r, g, b);
  }
}
// 高光圆
for (let y = 0; y < 520; y++) {
  for (let x = 0; x < 520; x++) {
    const dx = x - 160, dy = y - 140, d = Math.sqrt(dx * dx + dy * dy);
    if (d < 400) {
      const k = Math.pow(1 - d / 400, 2) * 0.35;
      const i = (y * S + x) * 4;
      buf[i] = Math.min(255, Math.round(buf[i] + 255 * k));
      buf[i + 1] = Math.min(255, Math.round(buf[i + 1] + 255 * k));
      buf[i + 2] = Math.min(255, Math.round(buf[i + 2] + 255 * k));
    }
  }
}
// 圆形底座
const cx = 512, cy = 512, R = 300;
for (let y = cy - R; y <= cy + R; y++) {
  for (let x = cx - R; x <= cx + R; x++) {
    const dx = x - cx, dy = y - cy, d = Math.sqrt(dx * dx + dy * dy);
    if (d <= R) {
      const i = (y * S + x) * 4;
      const k = 0.94;
      buf[i] = Math.round(buf[i] * (1 - k) + 255 * k);
      buf[i + 1] = Math.round(buf[i + 1] * (1 - k) + 255 * k);
      buf[i + 2] = Math.round(buf[i + 2] * (1 - k) + 255 * k);
    }
  }
}
// 播放三角（指向右）
function inTriangle(px, py, x1, y1, x2, y2, x3, y3) {
  const d1 = (px - x2) * (y1 - y2) - (x1 - x2) * (py - y2);
  const d2 = (px - x3) * (y2 - y3) - (x2 - x3) * (py - y3);
  const d3 = (px - x1) * (y3 - y1) - (x3 - x1) * (py - y1);
  const hasNeg = d1 < 0 || d2 < 0 || d3 < 0;
  const hasPos = d1 > 0 || d2 > 0 || d3 > 0;
  return !(hasNeg && hasPos);
}
for (let y = 340; y <= 690; y++) {
  for (let x = 400; x <= 700; x++) {
    if (inTriangle(x, y, 430, 356, 430, 668, 690, 512)) {
      const i = (y * S + x) * 4;
      buf[i] = 32; buf[i + 1] = 96; buf[i + 2] = 222;
    }
  }
}
// 四角星光
function spark(px, py, r) {
  for (let y = py - r; y <= py + r; y++) {
    for (let x = px - r; x <= px + r; x++) {
      const dx = Math.abs(x - px), dy = Math.abs(y - py);
      if (dx + dy < r && (dx === 0 || dy === 0 || dx + dy < r * 0.42)) set(x, y, 255, 255, 255);
    }
  }
}
spark(760, 272, 56); spark(812, 214, 34); spark(250, 780, 40);

// RGB PNG（无 alpha）
const rgb = Buffer.alloc(S * S * 3);
for (let i = 0, j = 0; i < buf.length; i += 4) { rgb[j++] = buf[i]; rgb[j++] = buf[i + 1]; rgb[j++] = buf[i + 2]; }
function crc32(b) { let c, crc = 0xFFFFFFFF; for (let i = 0; i < b.length; i++) { c = (crc ^ b[i]) & 0xFF; for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1; crc = (crc >>> 8) ^ c; } return (crc ^ 0xFFFFFFFF) >>> 0; }
function chunk(type, data) { const len = Buffer.alloc(4); len.writeUInt32BE(data.length, 0); const td = Buffer.concat([Buffer.from(type, 'ascii'), data]); const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td), 0); return Buffer.concat([len, td, crc]); }
const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(S, 0); ihdr.writeUInt32BE(S, 4); ihdr[8] = 8; ihdr[9] = 2;
const raw = Buffer.alloc((S * 3 + 1) * S);
for (let y = 0; y < S; y++) { raw[y * (S * 3 + 1)] = 0; rgb.copy(raw, y * (S * 3 + 1) + 1, y * S * 3, (y + 1) * S * 3); }
const png = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))]);
const out = path.join(__dirname, '..', 'AnimeRepublic', 'Assets.xcassets', 'AppIcon.appiconset', 'AppIcon-1024.png');
fs.writeFileSync(out, png);
console.log('wrote', out, png.length, 'bytes | colorType', png[25]);
