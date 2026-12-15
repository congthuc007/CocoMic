import { execFileSync } from 'node:child_process';
import { createPrivateKey, randomBytes, X509Certificate } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { isIPv4 } from 'node:net';
import { homedir, networkInterfaces } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';
import { createSignalingServer } from './server.mjs';

export function isLocalAddress(address) {
  if (!isIPv4(address)) return false;
  const [a, b] = address.split('.').map(Number);
  return a === 10 || a === 127 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168);
}

function availableAddresses() {
  return Object.values(networkInterfaces()).flat().filter((item) => item?.family === 'IPv4' && isLocalAddress(item.address));
}

function openssl() {
  const git = join(process.env.ProgramFiles || 'C:\\Program Files', 'Git', 'usr', 'bin', 'openssl.exe');
  const userGit = join(process.env.LOCALAPPDATA || homedir(), 'Programs', 'Git', 'usr', 'bin', 'openssl.exe');
  const bundled = process.platform === 'win32' && [git, userGit].find(existsSync);
  return process.env.COCOMIC_OPENSSL || bundled || 'openssl';
}

async function reusable(serverCert, serverKey, root, address) {
  try {
    const cert = new X509Certificate(await readFile(serverCert));
    const key = createPrivateKey(await readFile(serverKey));
    return Boolean(cert.checkIP(address)) && cert.verify(root.publicKey) && cert.checkPrivateKey(key) &&
      new Date(cert.validTo).getTime() > Date.now() + 86_400_000;
  } catch { return false; }
}

export async function lanCertificate(folder, address) {
  if (!isLocalAddress(address)) throw new Error('A private or loopback IPv4 address is required.');
  const binary = openssl();
  const command = (args) => execFileSync(binary, args, { windowsHide: true, stdio: 'pipe' });
  await mkdir(folder, { recursive: true, mode: 0o700 });
  const caFile = join(folder, 'CocoMic-Local-CA.cer');
  const caPem = join(folder, 'local-ca.pem');
  const caKey = join(folder, 'local-ca.key');
  if (!existsSync(caPem) && !existsSync(caKey)) {
    command(['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-sha256', '-days', '365', '-subj', '/CN=CocoMic Local Development CA',
      '-addext', 'basicConstraints=critical,CA:TRUE,pathlen:0', '-addext', 'keyUsage=critical,keyCertSign,cRLSign',
      '-keyout', caKey, '-out', caPem]);
  }
  const ca = await readFile(caPem);
  const root = new X509Certificate(ca);
  if (!root.checkPrivateKey(createPrivateKey(await readFile(caKey)))) {
    throw new Error('The development CA and key do not match. Choose a fresh --cert-dir for the test devices.');
  }
  await writeFile(caFile, root.raw);
  if (new Date(root.validTo).getTime() < Date.now() + 28 * 86_400_000) {
    throw new Error(`The development CA is expiring. Choose a fresh --cert-dir, then trust its new public CA on the test devices.`);
  }
  const serverCert = join(folder, `${address}.cer`);
  const serverKey = join(folder, `${address}.key`);
  if (!(await reusable(serverCert, serverKey, root, address))) {
    const scratch = await mkdtemp(join(folder, 'issue-'));
    try {
      const key = join(scratch, 'server.key');
      const csr = join(scratch, 'server.csr');
      const cert = join(scratch, 'server.cer');
      const ext = join(scratch, 'extensions.cnf');
      await writeFile(ext, `basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\nsubjectAltName=IP:${address}\n`, 'utf8');
      command(['req', '-new', '-newkey', 'rsa:2048', '-nodes', '-sha256', '-subj', `/CN=${address}`, '-keyout', key, '-out', csr]);
      command(['x509', '-req', '-in', csr, '-CA', caPem, '-CAkey', caKey, '-set_serial', `0x${randomBytes(16).toString('hex')}`,
        '-days', '28', '-sha256', '-extfile', ext, '-out', cert]);
      await rename(key, serverKey);
      await rename(cert, serverCert);
    } finally { await rm(scratch, { recursive: true, force: true }); }
  }
  return { tls: { cert: await readFile(serverCert), key: await readFile(serverKey), minVersion: 'TLSv1.2' }, ca, caFile };
}

async function main() {
  const { values } = parseArgs({ options: { address: { type: 'string' }, port: { type: 'string', default: '8443' },
    'laptop-port': { type: 'string' },
    'cert-dir': { type: 'string', default: join(process.env.LOCALAPPDATA || homedir(), 'CocoMic', 'lan-certificates') } } });
  const address = values.address;
  const matches = availableAddresses();
  if (!address || !matches.some((item) => item.address === address)) {
    throw new Error(`Set --address to the computer's Wi-Fi or Ethernet IP. Available: ${matches.map((item) => item.address).join(', ')}`);
  }
  const port = Number(values.port);
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('Use a port from 1024 to 65535.');
  const laptopPort = values['laptop-port'] === undefined ? undefined : Number(values['laptop-port']);
  if (laptopPort !== undefined && (!Number.isInteger(laptopPort) || laptopPort < 1024 || laptopPort > 65535 ||
      (address === '127.0.0.1' && port === laptopPort))) throw new Error('Choose a free laptop port from 1024 to 65535.');
  const { tls, caFile } = await lanCertificate(values['cert-dir'], address);
  const origin = new URL(`https://${address}:${port}`).origin;
  const app = createSignalingServer({ publicOrigin: origin, tls, laptopPort });
  app.server.listen(port, address, () => {
    console.log(`CocoMic HTTPS: ${origin}`);
    console.log(`Public CA certificate for your test devices: ${caFile}`);
  });
  if (app.laptopServer) app.laptopServer.listen(laptopPort, '127.0.0.1', () => {
    console.log(`CocoMic laptop: http://127.0.0.1:${laptopPort}/laptop?pair=1`);
  });
  for (const server of [app.server, app.laptopServer].filter(Boolean)) {
    server.once('error', (error) => { console.error(error.message); void app.close(); process.exitCode = 1; });
  }
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => void app.close());
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error) => { console.error(error.message); process.exitCode = 1; });
}
