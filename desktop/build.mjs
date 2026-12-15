import { readFile, mkdir, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';

const directory = fileURLToPath(new URL('.', import.meta.url));
const read = (path) => readFile(join(directory, path), 'utf8');
const [template, generator, voice, receiver, generatorLicense] = await Promise.all([
  read('index.html'),
  read('node_modules/qrcode-generator/dist/qrcode.js'),
  read('../web-mic/voice-output.js'),
  read('receiver.js'),
  read('../web-mic/qr/THIRD-PARTY-NOTICES.txt'),
]);
const scripts = [generator, voice, receiver].map((source) => `<script>\n${source}\n</script>`);
const notices = `<!--\n${generatorLicense}\n-->`;
const domain = process.env.COCOMIC_DOMAIN?.trim();
let pairingLink = '';
if (domain) {
  if (!/^[a-z0-9-]+(?:\.[a-z0-9-]+)*(?::\d{1,5})?$/i.test(domain)) {
    throw new Error('COCOMIC_DOMAIN must be a hostname, without https:// or a path.');
  }
  const url = new URL('/laptop?pair=1', `https://${domain}`);
  pairingLink = `<a class="button primary" href="${url.href}">Ghép QR và mã 4 số</a>`;
}
const html = template.replace('<!-- pin pairing link -->', () => pairingLink)
  .replace('<!-- bundled scripts -->', () => [...scripts, notices].join('\n'));

const build = join(directory, 'build');
await mkdir(build, { recursive: true });
const asset = join(build, 'receiver.html');
await writeFile(asset, html, 'utf8');

const compiler = join(process.env.WINDIR, 'Microsoft.NET', 'Framework', 'v4.0.30319', 'csc.exe');
execFileSync(compiler, [
  '/nologo', '/target:winexe', '/platform:anycpu', '/optimize+', '/reference:System.Windows.Forms.dll',
  `/out:${join(build, 'CocoMic.exe')}`, `/resource:${asset},CocoMic.Receiver`, join(directory, 'Launcher.cs'),
], { stdio: 'inherit' });
