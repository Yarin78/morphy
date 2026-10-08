// Puts what the desktop app bundles besides Electron in build/: the server jar with the web app
// in it (built by Maven with the with-ui profile), and a Java runtime with just the modules the
// server needs, made with jlink from the JDK that runs this (JAVA_HOME, or java on the PATH).
//
//   node scripts/prepare-resources.mjs [--skip-jar]
//
// The runtime is for this machine's architecture only.

import { execFileSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, rmSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const appDir = resolve(here, '..');
const repoDir = resolve(appDir, '../..');
const buildDir = join(appDir, 'build');
const jar = join(repoDir, 'morphy-server/target/morphy-server-0.1-SNAPSHOT.jar');

// What jdeps finds the server needing (jdeps --print-module-deps over the jar's classes and
// libraries), and the crypto and zip file system providers it can't see being used
const MODULES = [
  'java.base',
  'java.compiler',
  'java.desktop',
  'java.instrument',
  'java.management',
  'java.naming',
  'java.net.http',
  'java.prefs',
  'java.rmi',
  'java.scripting',
  'java.security.jgss',
  'java.sql',
  'jdk.crypto.ec',
  'jdk.jfr',
  'jdk.management',
  'jdk.unsupported',
  'jdk.zipfs',
];

function run(command, args, cwd = repoDir) {
  console.log(`> ${command} ${args.join(' ')}`);
  execFileSync(command, args, { cwd, stdio: 'inherit' });
}

function jdkTool(name) {
  return process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', name) : name;
}

mkdirSync(buildDir, { recursive: true });

if (!process.argv.includes('--skip-jar')) {
  run('mvn', ['-q', 'package', '-pl', 'morphy-server', '-am', '-Pwith-ui', '-DskipTests']);
}
if (!existsSync(jar)) {
  throw new Error(`There is no server jar at ${jar}`);
}
copyFileSync(jar, join(buildDir, 'morphy-server.jar'));

const jre = join(buildDir, 'jre');
rmSync(jre, { recursive: true, force: true });
run(jdkTool('jlink'), [
  '--add-modules',
  MODULES.join(','),
  '--strip-debug',
  '--no-header-files',
  '--no-man-pages',
  '--compress',
  'zip-6',
  '--output',
  jre,
]);
console.log(`The server jar and a Java runtime for it are in ${buildDir}`);
