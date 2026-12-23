import { paths } from '../routes/paths';

interface FromState {
  from?: { pathname?: unknown; search?: unknown };
}

/** Адрес, куда вернуть после входа: только внутренний путь из состояния роутера, иначе главная. */
export function returnTarget(state: unknown): string {
  const from = (state as FromState | null)?.from;
  const pathname = from?.pathname;
  if (typeof pathname !== 'string' || !pathname.startsWith('/') || pathname.startsWith('//')) {
    return paths.home;
  }
  if (pathname === paths.login || pathname === paths.register) {
    return paths.home;
  }
  return pathname + (typeof from?.search === 'string' ? from.search : '');
}
