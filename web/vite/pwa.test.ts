// @vitest-environment node
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { build } from 'vite';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { pwaOptions } from './pwa.ts';

const API_PREFIXES = ['auth', 'accounts', 'transfers', 'notifications'];

interface Manifest {
  name: string;
  display: string;
  icons: { src: string; sizes: string; purpose?: string }[];
}

describe('настройки service worker', () => {
  it('нет правил кэширования запросов во время работы', () => {
    expect(pwaOptions.workbox?.runtimeCaching).toBeUndefined();
  });

  it('новая версия ждёт согласия пользователя', () => {
    expect(pwaOptions.registerType).toBe('prompt');
  });
});

describe('сборка', () => {
  const outDir = mkdtempSync(join(tmpdir(), 'transfers-pwa-'));
  const read = (name: string) => readFileSync(join(outDir, name), 'utf8');

  beforeAll(async () => {
    await build({ logLevel: 'silent', build: { outDir, emptyOutDir: true } });
  }, 60_000);

  afterAll(() => {
    rmSync(outDir, { recursive: true, force: true });
  });

  it('создаёт манифест, все значки из него существуют', () => {
    const manifest = JSON.parse(read('manifest.webmanifest')) as Manifest;
    expect(manifest).toMatchObject({ name: 'Transfers', display: 'standalone' });
    expect(manifest.icons.map((icon) => icon.sizes)).toEqual(['192x192', '512x512', '512x512']);
    expect(manifest.icons.some((icon) => icon.purpose === 'maskable')).toBe(true);
    for (const icon of manifest.icons) {
      expect(existsSync(join(outDir, icon.src)), icon.src).toBe(true);
    }
    expect(read('index.html')).toContain('manifest.webmanifest');
  });

  it('service worker хранит только файлы приложения, путей API в нём нет', () => {
    const sw = read('sw.js');
    // сборка может быть и сжатой (`url:"…"`), и нет (`"url": "…"`)
    const urls = [...sw.matchAll(/["']?url["']?:\s*["']([^"']+)["']/g)].map(
      (match) => match[1] ?? '',
    );
    expect(urls).toContain('index.html');
    for (const url of urls) {
      expect(existsSync(join(outDir, url)), url).toBe(true);
      expect(API_PREFIXES).not.toContain(url.split('/')[0]);
    }
    // единственный зарегистрированный маршрут: переход по адресу отдаёт index.html
    expect(sw.match(/registerRoute\(/g)).toHaveLength(1);
    expect(sw).toContain('NavigationRoute');
  });
});
