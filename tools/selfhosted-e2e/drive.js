'use strict';
const S = process.env.EMBER_SERVER || require('path').resolve(__dirname, '../../../ember-server');
const { spawn } = require('child_process');
const fs = require('fs'), os = require('os'), path = require('path');
process.env.EMBER_ACCOUNTS_MODE = 'local';
delete process.env.EMBER_OWNER;
const { startServer } = require(S + '/src/index');
const { tmpDir, api, wsClient } = require(S + '/test/helpers');
const { execFileSync } = require('child_process');
function classpath(tmp) {
  const core = path.resolve(__dirname, '../../core/build/classes/java/main');
  if (!fs.existsSync(core)) throw new Error('build core first: gradle :core:compileJava');
  // what a Minecraft server brings itself: gson and log4j (LIBS=/path/to/a.jar:/path/to/b.jar, or the ones gradle fetched)
  const root = path.join(os.homedir(), '.gradle/caches/modules-2/files-2.1');
  const find = d => fs.readdirSync(d, { withFileTypes: true }).flatMap(e => (e.isDirectory() ? find(path.join(d, e.name)) : /^(gson|log4j-api|log4j-core)-[\d.]+\.jar$/.test(e.name) ? [path.join(d, e.name)] : []));
  const libs = process.env.LIBS || ['com.google.code.gson/gson/2.10.1', 'org.apache.logging.log4j/log4j-api/2.19.0', 'org.apache.logging.log4j/log4j-core/2.19.0'].map(x => find(path.join(root, x))[0]).join(path.delimiter);
  const out = path.join(tmp, 'classes');
  const javac = process.env.JAVA ? path.join(path.dirname(process.env.JAVA), 'javac') : 'javac';
  execFileSync(javac, ['-cp', `${core}${path.delimiter}${libs}`, '-d', out, path.join(__dirname, 'Harness.java')], { stdio: 'inherit' });
  return [core, libs, out].join(path.delimiter);
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function until(fn, ms = 15000, what = '') { const t = Date.now(); for (;;) { const v = await fn(); if (v) return v; if (Date.now() - t > ms) throw new Error('timeout: ' + what); await sleep(100); } }
(async () => {
  const dir = tmpDir();
  const inst = await startServer({ dataDir: dir, port: 0, host: '127.0.0.1', restart: () => {} });
  require(S + '/src/plugins/gateway')._test.set({ listMinAge: 0 });
  const base = inst.url;
  console.log('instance', base);
  const r = await api(base).post('/api/v1/auth/register', { username: 'alice', password: 'correct horse battery' });
  const a = api(base, r.body.session);
  await a.post('/api/v1/instance/claim', { code: inst.setup.current() });
  const sid = (await a.post('/api/v1/servers', { name: 'Craft', join_policy: 'open' })).body.server.sid;
  const ws = await wsClient(base).login(r.body.session);

  const mcDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mc-'));
  fs.writeFileSync(path.join(mcDir, 'config.properties'), 'server=http://127.0.0.1:1'); // (never the real one)
  const java = spawn(process.env.JAVA || 'java', ['-cp', classpath(mcDir), 'Harness', mcDir], { stdio: ['pipe', 'pipe', 'inherit'] });
  let out = '';
  java.stdout.on('data', d => { out += d; process.stdout.write('  [mc] ' + String(d).replace(/\n(?=.)/g, '\n  [mc] ')); });
  const send = l => java.stdin.write(l + '\n');
  const ok = (c, m) => { if (!c) { console.log('FAIL', m); process.exitCode = 1; } else console.log('PASS', m); };
  try {
    await until(() => /TAG (\S+) IID (\S+)/.test(out), 10000, 'harness start');
    const [, tag, iid] = out.match(/TAG (\S+) IID (\S+)/);
    send('server ' + base.replace('127.0.0.1', 'localhost') + '/');
    await until(() => out.includes('Not linked yet'), 15000, 'ready banner');
    ok(true, 'connected and said how to link it');
    const list = await until(async () => { const x = await a.get(`/api/v1/plugins/connected?sid=${sid}`); return x.body.plugins?.find(i => i.iid === iid) && x.body; }, 15000, 'connected list');
    ok(list.plugins.find(i => i.iid === iid).pairing_tag === tag, 'shows up in the connected plugins with its pairing tag');
    const ch = (await a.post(`/api/v1/servers/${sid}/channels`, { name: 'mc', type: 'dynamic' })).body.channel;
    const D = `/api/v1/dynamic/channels/${ch.cid}`, act = async (id, b) => { const x = await a.post(`${D}/action`, { id, ...b }); if (x.status !== 200) throw new Error(`${id}: ${JSON.stringify(x.body)}`); return x.body; };
    const find = (o, t) => (Array.isArray(o) ? o : Object.values(o)).flatMap(x => (x && typeof x === 'object' ? [...(x.type === t ? [x] : []), ...find(x, t)] : []));
    const shown = async (fn, what) => until(async () => { const x = (await a.get(D)).body; return fn(x) && x; }, 8000, what);
    ok((await a.post(`/api/v1/plugins/connected/${iid}/link`, { sid, cid: ch.cid })).status === 200, 'admin picks it from the list');
    await until(() => /Linked to Craft/.test(out), 10000, 'linked frame');
    await shown(x => find(x.view.body, 'list').some(l => l.id === 'purpose'), 'setup page');
    ok(true, 'it asks what the channel is for');
    // join info
    const setUp = async (purpose, values) => { await act('purpose', { value: purpose }); await shown(x => x.personal && find(x.personal.view.body, 'form').length, 'settings form'); await act('save', { values }); await shown(x => !x.personal, 'form closed'); };
    await setUp('info', { address: 'play.example.net', show_players: true });
    send('join Notch');
    const info = await shown(x => find(x.view.body, 'code').some(c => c.text === 'play.example.net') && JSON.stringify(x.view).includes('Notch'), 'join info');
    ok(info.view.access === 'everyone' && find(info.view.body, 'progress')[0].value === 1, 'join info has the address and who is playing');
    // the same channel as a console
    await act('$settings'); await act('choose');
    await setUp('console', {});
    const con = await shown(x => find(x.view.body, 'log').length, 'console');
    ok(con.view.access === 'managers', 'the console is for managers only');
    await act('run', { values: { line: '/list' } });
    await shown(x => { const t = JSON.stringify(x.logs.console?.lines || []); return t.includes('> list') && t.includes('ran: list') && t.includes('DONE'); }, 'output');
    ok(true, 'commands run, with their output under them');
    send('typed say hi');
    await until(async () => (await a.get(`/api/v1/plugins/servers/${sid}/audit`)).body.entries.some(e => e.command === '[CONSOLE] say hi'), 8000, 'audit');
    ok(true, 'what is typed in the server console is in the log too');
    // and as a chat
    await act('$settings'); await act('choose');
    await setUp('chat', { address: '', 'events.join': false });
    await shown(x => x.view.mode === 'chat', 'chat');
    send('join Jeb');
    send('die was blown up by Creeper');
    const died = await ws.waitFor(f => f.type === 'chat_message' && f.message.channel === ch.cid && f.message.app?.style === 'event');
    ok(died.message.body === 'was blown up by Creeper' && died.message.author.username === 'Notch', 'deaths are a line in the chat, joins are off');
    send('chat hello from minecraft');
    const m = await ws.waitFor(f => f.type === 'chat_message' && f.message.channel === ch.cid && f.message.author?.bridge === 'minecraft' && !f.message.app?.style);
    ok(m.message.body === 'hello from minecraft', 'Minecraft chat reaches the Ember channel');
    await a.post(`/api/v1/channels/${ch.cid}/messages`, { message: 'hi miners' });
    await until(() => /BROADCAST .*hi miners/.test(out), 10000, 'broadcast');
    ok(true, 'Ember chat reaches Minecraft');
    send('status');
    await until(() => /CMD Ember: localhost:\d+/.test(out) && /CMD Linked: Craft/.test(out), 5000, 'status');
    ok(true, '`ember status` shows the instance and the link');
    const cfg = fs.readFileSync(path.join(mcDir, 'config.properties'), 'utf8');
    ok(/^server=http:\/\/localhost:\d+$/m.test(cfg), 'server= saved in config.properties');
    send('server nookara');
    await until(() => /Now connecting to chat.nookara.cc/.test(out), 5000, 'reset');
    ok(/^server=$/m.test(fs.readFileSync(path.join(mcDir, 'config.properties'), 'utf8')), '`ember server nookara` resets');
    send('server ftp://nope');
    await until(() => /doesn't look like an Ember address/.test(out), 5000, 'bad url');
    ok(true, 'bad URLs are refused');
  } catch (e) { console.log('FAIL', e.message); process.exitCode = 1; }
  java.kill(); ws.close(); await inst.close(); fs.rmSync(dir, { recursive: true, force: true }); fs.rmSync(mcDir, { recursive: true, force: true });
  process.exit();
})();
