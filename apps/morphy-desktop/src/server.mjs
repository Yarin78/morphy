// The server the desktop app shows: morphy-server in its local profile, on this machine.
//
// One server serves a home (the user's databases and their configuration), so when one already
// runs for the home - the companion, or a server started by hand - the app uses it rather than
// starting another. Otherwise it starts one with the bundled Java runtime (or, when run from the
// source tree, the JDK on the machine and the jar Maven built), on the port the companion would
// use, so that the web app's state, kept per origin, stays the same from one start to the next.
// If that port is taken by something else, any free port does.

import { spawn } from 'node:child_process';
import { existsSync, readFileSync, rmSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export const DEFAULT_PORT = 47470;
const START_TIMEOUT_MS = 90_000;
const OUTPUT_LINES_KEPT = 60;

const here = dirname(fileURLToPath(import.meta.url));

/** The Java executable and server jar: the bundled ones, or those of the source tree. */
function serverFiles(packaged) {
  if (packaged) {
    return {
      java: join(process.resourcesPath, 'jre', 'bin', 'java'),
      jar: join(process.resourcesPath, 'morphy-server.jar'),
    };
  }
  const javaHome = process.env.JAVA_HOME;
  return {
    java: process.env.MORPHY_JAVA ?? (javaHome ? join(javaHome, 'bin', 'java') : 'java'),
    jar:
      process.env.MORPHY_SERVER_JAR ??
      resolve(here, '../../../morphy-server/target/morphy-server-0.1-SNAPSHOT.jar'),
  };
}

/** What run/server.json says about the server running for a home, if one does. */
function readServerInfo(home) {
  try {
    return JSON.parse(readFileSync(join(home, 'run', 'server.json'), 'utf8'));
  } catch {
    return null;
  }
}

function isAlive(pid) {
  try {
    process.kill(pid, 0);
    return true;
  } catch (e) {
    return e.code === 'EPERM';
  }
}

async function isHealthy(url) {
  try {
    const res = await fetch(new URL('/api/health', url), { signal: AbortSignal.timeout(2000) });
    return res.ok;
  } catch {
    return false;
  }
}

/** The server already running for a home, if there is one that answers. */
async function runningServer(home) {
  const info = readServerInfo(home);
  if (info && isAlive(info.pid) && (await isHealthy(info.url))) {
    return info;
  }
  return null;
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

/**
 * Starts a server for a home on a port, and waits until it listens. Rejects with the server's
 * last output if it stops or doesn't start in time; `portTaken` tells whether it was because the
 * port was in use.
 */
async function startServer({ java, jar, home, port, logFile }) {
  rmSync(join(home, 'run', 'server.json'), { force: true });
  const child = spawn(
    java,
    [
      '-Djava.awt.headless=true',
      '-jar',
      jar,
      '--spring.profiles.active=local',
      `--app.home=${home}`,
      `--server.port=${port}`,
    ],
    { stdio: ['ignore', 'pipe', 'pipe'] }
  );

  const output = [];
  const keep = (chunk) => {
    output.push(...chunk.toString().split('\n').filter(Boolean));
    output.splice(0, Math.max(0, output.length - OUTPUT_LINES_KEPT));
  };
  child.stdout.on('data', keep);
  child.stderr.on('data', keep);

  let exited = null;
  const failure = (message) => {
    const error = new Error(`${message}\n\n${output.join('\n')}\n\nThe server's log: ${logFile}`);
    error.portTaken = output.some((line) => /Port \d+ was already in use/.test(line));
    return error;
  };
  child.on('exit', (code, signal) => (exited = { code, signal }));
  child.on('error', (e) => (exited = { error: e }));

  const deadline = Date.now() + START_TIMEOUT_MS;
  while (Date.now() < deadline) {
    if (exited) {
      throw failure(
        exited.error
          ? `Couldn't run Java (${java}): ${exited.error.message}`
          : `The server stopped (${exited.signal ?? `exit code ${exited.code}`})`
      );
    }
    const info = readServerInfo(home);
    if (info?.pid === child.pid) {
      return { ...info, child };
    }
    await sleep(100);
  }
  child.kill();
  throw failure('The server took too long to start');
}

/**
 * The server for a home: the one running already, or a new one. A new one comes with `child`,
 * its process, which is the app's to stop; one that ran already is left running.
 */
export async function ensureServer({ home, packaged }) {
  const running = await runningServer(home);
  if (running) {
    return running;
  }
  const { java, jar } = serverFiles(packaged);
  if (!existsSync(jar)) {
    throw new Error(`There is no server jar at ${jar}. Build it with: npm run prepare-resources`);
  }
  const logFile = join(home, 'logs', 'morphy-server.log');
  try {
    return await startServer({ java, jar, home, port: DEFAULT_PORT, logFile });
  } catch (e) {
    if (!e.portTaken) throw e;
    // Another server, or some other program, has the port. If it's a server for this home that
    // started meanwhile, use it
    const started = await runningServer(home);
    if (started) return started;
    return await startServer({ java, jar, home, port: 0, logFile });
  }
}

/** Stops a server the app started, waiting for it to close its databases. */
export function stopServer(child, timeoutMs = 10_000) {
  return new Promise((resolveStopped) => {
    if (child.exitCode !== null || child.signalCode !== null) {
      resolveStopped();
      return;
    }
    const timer = setTimeout(() => child.kill('SIGKILL'), timeoutMs);
    child.once('exit', () => {
      clearTimeout(timer);
      resolveStopped();
    });
    child.kill('SIGTERM');
  });
}
