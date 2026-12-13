const { execFileSync, spawn } = require('node:child_process');
const { once } = require('node:events');
const net = require('node:net');
const { readFileSync, readdirSync } = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { createInterface } = require('node:readline/promises');
const { setTimeout: delay } = require('node:timers/promises');

const android = path.join(__dirname, '..');
const api = path.join(android, '../tea-taste-api');
const container = 'teaform-it-' + randomUUID().slice(0, 12);
const windows = process.platform === 'win32';
const device = process.argv.includes('--device');
const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', timeout: 45_000 }).trim();

async function until(label, probe, timeout = 45_000) {
  const end = Date.now() + timeout;
  do {
    try {
      if (await probe()) return;
    } catch {
      // The service can refuse requests while it is starting.
    }
    await delay(400);
  } while (Date.now() < end);
  throw Error('Timed out waiting for ' + label);
}

async function ephemeralPort() {
  const listener = net.createServer().listen(0, '127.0.0.1');
  await once(listener, 'listening');
  const port = listener.address().port;
  await new Promise((resolve, reject) => listener.close(error => error ? reject(error) : resolve()));
  return port;
}

async function deviceSession(apiUrl) {
  const email = 'emulator@example.com';
  const password = 'Testing1!';
  const call = async (route, options = {}) => {
    const response = await fetch(apiUrl + route, {
      ...options,
      redirect: 'error',
      signal: AbortSignal.timeout(5000),
    });
    if (!response.ok) throw Error(route + ' returned HTTP ' + response.status);
    return response;
  };
  const post = (route, body) => call(route, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  await post('sign-up', { name: 'Emulator taster', email, password });
  console.log('Emulator API: http://10.0.2.2:3001/');
  console.log('Disposable account: ' + email + ' / ' + password);
  const terminal = createInterface({ input: process.stdin, output: process.stdout });
  const interrupt = new AbortController();
  const stop = () => interrupt.abort();
  process.once('SIGINT', stop);
  terminal.once('SIGINT', stop);
  try {
    await terminal.question('Press Enter to print the saved tastings and stop the local API\n', { signal: interrupt.signal });
    const login = await post('sign-in', { email, password });
    const cookie = login.headers.getSetCookie().find(value => value.startsWith('jwt='));
    if (!cookie) throw Error('Local API did not set a session cookie');
    const bootstrap = await call('sync/bootstrap', { headers: { Cookie: cookie.split(';')[0] } });
    console.log(JSON.stringify(await bootstrap.json(), null, 2));
  } finally {
    terminal.close();
    process.removeListener('SIGINT', stop);
  }
}

async function run() {
  let server;
  let startedMongo = false;
  try {
    docker('run', '-d', '--name', container, '-p', '127.0.0.1::27017', 'mongo:6', '--replSet', 'rs0', '--bind_ip_all');
    startedMongo = true;
    const port = docker('port', container, '27017/tcp').split(':').at(-1);
    const mongosh = code => docker('exec', container, 'mongosh', '--quiet', '--eval', code);
    await until('MongoDB ping', () => mongosh('db.adminCommand({ping:1}).ok') === '1');
    mongosh("rs.initiate({_id:'rs0',members:[{_id:0,host:'localhost:27017'}]})");
    await until('MongoDB writable primary', () => mongosh('db.hello().isWritablePrimary') === 'true');

    const apiPort = device ? 3001 : await ephemeralPort();
    const apiUrl = 'http://127.0.0.1:' + apiPort + '/';
    const env = {
      // Only the test API and the disposable database are configured here.
      PATH: process.env.PATH,
      SystemRoot: process.env.SystemRoot,
      TEMP: process.env.TEMP,
      TMP: process.env.TMP,
      NODE_ENV: 'test',
      API_MONGO_URI: 'mongodb://127.0.0.1:' + port + '/teaform-it?directConnection=true',
      PORT: String(apiPort),
    };
    execFileSync(process.execPath, ['utils/migrateSyncFoundation.js', '--apply'], { cwd: api, env, stdio: 'inherit', timeout: 60_000 });
    server = spawn(process.execPath, ['app.js'], { cwd: api, env, stdio: 'ignore', windowsHide: true });
    await once(server, 'spawn');
    await until('the local API', async () => {
      const response = await fetch(apiUrl + 'settings', { signal: AbortSignal.timeout(2000), redirect: 'error' });
      return response.ok;
    });
    if (device) {
      await deviceSession(apiUrl);
      return;
    }
    const command = windows ? 'cmd.exe' : './gradlew';
    const args = windows ? ['/d', '/c', '.\\gradlew.bat', ':app:integrationTest'] : [':app:integrationTest'];
    execFileSync(command, args, {
      cwd: android,
      env: { ...process.env, TEAFORM_INTEGRATION_URL: apiUrl },
      stdio: 'inherit',
      timeout: 240_000,
    });
  } finally {
    try {
      if (server && server.exitCode === null && server.signalCode === null) {
        const exiting = once(server, 'exit');
        server.kill('SIGTERM');
        await Promise.race([exiting, delay(5000, null, { ref: false }).then(() => server.kill('SIGKILL'))]);
      }
    } finally {
      if (startedMongo) docker('rm', '-f', container);
    }
  }
  const results = path.join(android, 'app/build/test-results/integrationTest');
  const totals = { tests: 0, failures: 0, skipped: 0 };
  for (const file of readdirSync(results).filter(file => file.startsWith('TEST-') && file.endsWith('.xml'))) {
    const suite = readFileSync(path.join(results, file), 'utf8').match(/<testsuite [^>]+>/)?.[0] || '';
    for (const key of Object.keys(totals)) totals[key] += Number(suite.match(new RegExp(key + '="([0-9]+)"'))?.[1] || 0);
  }
  if (totals.tests === 0) throw Error('No integration tests ran');
  console.log('Integration: ' + totals.tests + ' tests, ' + totals.failures + ' failed, ' + totals.skipped + ' skipped');
}

run().catch(error => {
  console.error(error.message);
  process.exitCode = 1;
});

