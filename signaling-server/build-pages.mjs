import { copyFile, cp, mkdir } from 'node:fs/promises';
import { resolve, join } from 'node:path';

const destination = resolve(process.argv[2] ?? 'build/pages');
await mkdir(destination, { recursive: true });
await cp(new URL('../web-mic/qr/', import.meta.url), destination, { recursive: true });
await copyFile(new URL('../web-mic/mic.css', import.meta.url), join(destination, 'mic.css'));
await copyFile(new URL('node_modules/qrcode-generator/dist/qrcode.mjs', import.meta.url), join(destination, 'qrcode.mjs'));
