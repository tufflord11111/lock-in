// `pnpm android:build` → gradlew assembleDebug, using Android Studio's bundled JDK when it is installed.
// Gradle stays out of pnpm: apps/android has no package.json.
import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const env = { ...process.env };

const studioJbr = {
  win32: 'C:\\Program Files\\Android\\Android Studio\\jbr',
  darwin: '/Applications/Android Studio.app/Contents/jbr/Contents/Home',
}[process.platform];
if (studioJbr && existsSync(studioJbr)) env.JAVA_HOME = studioJbr;

const defaultSdk = {
  win32: join(process.env.LOCALAPPDATA ?? '', 'Android', 'Sdk'),
  darwin: join(homedir(), 'Library', 'Android', 'sdk'),
  linux: join(homedir(), 'Android', 'Sdk'),
}[process.platform];
if (!env.ANDROID_HOME && defaultSdk && existsSync(defaultSdk)) env.ANDROID_HOME = defaultSdk;

// Full path: cmd skips the current directory when NoDefaultCurrentDirectoryInExePath is set.
const gradlew = join(root, process.platform === 'win32' ? 'gradlew.bat' : 'gradlew');
const result = spawnSync(gradlew, ['assembleDebug', ...process.argv.slice(2)], {
  cwd: root,
  env,
  stdio: 'inherit',
  shell: process.platform === 'win32',
});
process.exit(result.status ?? 1);
