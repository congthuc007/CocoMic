import { readFile, mkdir, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';

const directory = fileURLToPath(new URL('.', import.meta.url));
const read = (path) => readFile(join(directory, path), 'utf8');
const [template, generator, scanner, receiver, generatorLicense, scannerLicense] = await Promise.all([
  read('index.html'),
  read('node_modules/qrcode-generator/dist/qrcode.js'),
  read('node_modules/jsqr/dist/jsQR.js'),
  read('receiver.js'),
  read('../web-mic/qr/THIRD-PARTY-NOTICES.txt'),
  read('node_modules/jsqr/LICENSE'),
]);
const scripts = [generator, scanner, receiver].map((source) => `<script>\n${source}\n</script>`);
const notices = `<!--\nqrcode-generator\n${generatorLicense}\njsQR\n${scannerLicense}\n-->`;
const html = template.replace('<!-- bundled scripts -->', () => [...scripts, notices].join('\n'));

const build = join(directory, 'build');
await mkdir(build, { recursive: true });
const asset = join(build, 'receiver.html');
await writeFile(asset, html, 'utf8');

const compiler = join(process.env.WINDIR, 'Microsoft.NET', 'Framework', 'v4.0.30319', 'csc.exe');
execFileSync(compiler, [
  '/nologo', '/target:winexe', '/platform:anycpu', '/optimize+', '/reference:System.Windows.Forms.dll',
  `/out:${join(build, 'CocoMic.exe')}`, `/resource:${asset},CocoMic.Receiver`, join(directory, 'Launcher.cs'),
], { stdio: 'inherit' });
