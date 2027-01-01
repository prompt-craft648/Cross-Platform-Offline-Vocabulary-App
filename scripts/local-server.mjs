import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const projectRoot = path.resolve(__dirname, '..');
const distDir = path.join(projectRoot, 'dist');
const pidFile = path.join(__dirname, '.server.pid');

const port = Number(process.argv[2] || process.env.PORT || 4173);

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.ico': 'image/x-icon',
  '.txt': 'text/plain; charset=utf-8',
  '.wasm': 'application/wasm',
};

function removePidFile() {
  try {
    if (fs.existsSync(pidFile)) {
      const current = fs.readFileSync(pidFile, 'utf8').trim();
      if (current === String(process.pid)) {
        fs.unlinkSync(pidFile);
      }
    }
  } catch {
    // Ignore cleanup errors
  }
}

const servers = [];

function shutdownAll() {
  for (const s of servers) {
    try {
      s.close();
    } catch {
      // Ignore
    }
  }
  removePidFile();
  setTimeout(() => process.exit(0), 150).unref();
}

function handleRequest(req, res) {
  const method = (req.method || 'GET').toUpperCase();
  const rawUrl = req.url || '/';
  const pathname = decodeURIComponent(rawUrl.split('?')[0]);

  if (pathname === '/__wordapp_health') {
    res.writeHead(200, {
      'Content-Type': 'text/plain; charset=utf-8',
      'Cache-Control': 'no-store',
    });
    res.end('word-app-ok');
    return;
  }

  if (pathname === '/__wordapp_shutdown' && method === 'POST') {
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('bye');
    shutdownAll();
    return;
  }

  if (method !== 'GET' && method !== 'HEAD') {
    res.writeHead(405, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Method Not Allowed');
    return;
  }

  const relPath = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '');
  let targetPath = path.resolve(distDir, relPath);

  // Prevent path traversal outside dist/
  if (!targetPath.startsWith(distDir)) {
    res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Forbidden');
    return;
  }

  if (!fs.existsSync(targetPath) || fs.statSync(targetPath).isDirectory()) {
    targetPath = path.join(distDir, 'index.html');
  }

  if (!fs.existsSync(targetPath)) {
    res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('dist/index.html not found. Please run npm run build.');
    return;
  }

  const ext = path.extname(targetPath).toLowerCase();
  const contentType = MIME_TYPES[ext] || 'application/octet-stream';
  const baseName = path.basename(targetPath);
  const noCache =
    baseName === 'index.html' ||
    baseName === 'sw.js' ||
    baseName === 'manifest.webmanifest';

  res.writeHead(200, {
    'Content-Type': contentType,
    'Cache-Control': noCache ? 'no-cache' : 'public, max-age=31536000, immutable',
  });

  if (method === 'HEAD') {
    res.end();
    return;
  }

  fs.createReadStream(targetPath).pipe(res);
}

// Primary IPv4 loopback listener
const ipv4Server = http.createServer(handleRequest);
ipv4Server.on('error', (err) => {
  if (err && err.code === 'EADDRINUSE') {
    process.exit(0);
  }
  console.error(err);
  process.exit(1);
});
ipv4Server.listen(port, '127.0.0.1', () => {
  servers.push(ipv4Server);
  try {
    fs.writeFileSync(pidFile, String(process.pid), 'utf8');
  } catch {
    // Ignore PID file write errors
  }
});

// Secondary IPv6 loopback listener so http://localhost:4173 responds immediately on Windows
const ipv6Server = http.createServer(handleRequest);
ipv6Server.on('error', () => {
  // Ignore if IPv6 loopback is unavailable or already bound
});
ipv6Server.listen(port, '::1', () => {
  servers.push(ipv6Server);
});

process.on('SIGINT', shutdownAll);
process.on('SIGTERM', shutdownAll);
