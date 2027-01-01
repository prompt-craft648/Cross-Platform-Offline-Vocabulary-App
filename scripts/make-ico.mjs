import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const pngPath = path.resolve(__dirname, '..', 'public', 'icon-192.png');
const icoPath = path.resolve(__dirname, 'app.ico');

const png = fs.readFileSync(pngPath);

// Build a standard Windows PNG-inside-ICO container (6-byte ICONDIR + 16-byte ICONDIRENTRY + PNG payload)
const header = Buffer.alloc(6 + 16);
header.writeUInt16LE(0, 0); // Reserved
header.writeUInt16LE(1, 2); // Type: 1 = ICO
header.writeUInt16LE(1, 4); // Image count: 1

header.writeUInt8(192, 6); // Width (192px)
header.writeUInt8(192, 7); // Height (192px)
header.writeUInt8(0, 8); // Color palette
header.writeUInt8(0, 9); // Reserved
header.writeUInt16LE(1, 10); // Color planes
header.writeUInt16LE(32, 12); // Bits per pixel
header.writeUInt32LE(png.length, 14); // Image size in bytes
header.writeUInt32LE(22, 18); // Offset to PNG bytes

fs.writeFileSync(icoPath, Buffer.concat([header, png]));
console.log(`Generated ${icoPath} (${header.length + png.length} bytes)`);
