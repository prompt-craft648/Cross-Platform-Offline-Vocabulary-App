import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c >>> 1) ^ (c & 1 ? 0xedb88320 : 0);
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function makeChunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const typeBuf = Buffer.from(type, 'ascii');
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
  return Buffer.concat([len, typeBuf, data, crcBuf]);
}

function createPng(size) {
  const raw = Buffer.alloc(size * (size * 4 + 1));
  const cornerR = size * 0.22;
  const cardPadX = size * 0.17;
  const cardPadY = size * 0.21;
  const cardR = size * 0.07;

  const isInsideRoundedRect = (x, y, rx, ry, rw, rh, rad) => {
    if (x < rx || x > rx + rw || y < ry || y > ry + rh) return false;
    const cx = Math.max(rx + rad, Math.min(x, rx + rw - rad));
    const cy = Math.max(ry + rad, Math.min(y, ry + rh - rad));
    const dx = x - cx;
    const dy = y - cy;
    return dx * dx + dy * dy <= rad * rad;
  };

  for (let y = 0; y < size; y++) {
    const rowStart = y * (size * 4 + 1);
    raw[rowStart] = 0;
    for (let x = 0; x < size; x++) {
      const idx = rowStart + 1 + x * 4;
      const inOuter = isInsideRoundedRect(x, y, 0, 0, size - 1, size - 1, cornerR);
      if (!inOuter) {
        raw[idx] = 0;
        raw[idx + 1] = 0;
        raw[idx + 2] = 0;
        raw[idx + 3] = 0;
        continue;
      }

      const inCard = isInsideRoundedRect(
        x,
        y,
        cardPadX,
        cardPadY,
        size - cardPadX * 2,
        size - cardPadY * 2,
        cardR
      );

      if (inCard) {
        // Draw two horizontal accent bars and a blue badge inside card
        const inBar1 = isInsideRoundedRect(
          x,
          y,
          size * 0.25,
          size * 0.31,
          size * 0.5,
          size * 0.065,
          size * 0.032
        );
        const inBar2 = isInsideRoundedRect(
          x,
          y,
          size * 0.25,
          size * 0.42,
          size * 0.36,
          size * 0.05,
          size * 0.025
        );
        const inBadge = isInsideRoundedRect(
          x,
          y,
          size * 0.25,
          size * 0.54,
          size * 0.5,
          size * 0.14,
          size * 0.05
        );

        if (inBar1) {
          raw[idx] = 15;
          raw[idx + 1] = 118;
          raw[idx + 2] = 110;
          raw[idx + 3] = 255;
        } else if (inBar2) {
          raw[idx] = 153;
          raw[idx + 1] = 246;
          raw[idx + 2] = 228;
          raw[idx + 3] = 255;
        } else if (inBadge) {
          raw[idx] = 37;
          raw[idx + 1] = 99;
          raw[idx + 2] = 235;
          raw[idx + 3] = 255;
        } else {
          raw[idx] = 247;
          raw[idx + 1] = 247;
          raw[idx + 2] = 244;
          raw[idx + 3] = 255;
        }
      } else {
        raw[idx] = 15;
        raw[idx + 1] = 118;
        raw[idx + 2] = 110;
        raw[idx + 3] = 255;
      }
    }
  }

  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const compressed = zlib.deflateSync(raw);
  return Buffer.concat([
    signature,
    makeChunk('IHDR', ihdr),
    makeChunk('IDAT', compressed),
    makeChunk('IEND', Buffer.alloc(0)),
  ]);
}

const publicDir = path.resolve('public');
fs.mkdirSync(publicDir, { recursive: true });
fs.writeFileSync(path.join(publicDir, 'icon-192.png'), createPng(192));
fs.writeFileSync(path.join(publicDir, 'icon-512.png'), createPng(512));
console.log('Generated icon-192.png and icon-512.png');
