import { plural } from '../lib/plural';
import { ApiError, NetworkError } from './errors';

/** «45 с», «3 мин»: для сообщений вида «повторите через …». */
export function formatWait(seconds: number): string {
  if (seconds < 60) {
    return `${String(Math.max(1, Math.ceil(seconds)))} с`;
  }
  return `${String(Math.ceil(seconds / 60))} мин`;
}

/** «45 секунд», «1 минуту», «14 минут»: для фраз вида «повторите через …». */
export function formatWaitWords(seconds: number): string {
  if (seconds < 60) {
    const n = Math.max(1, Math.ceil(seconds));
    return `${String(n)} ${plural(n, ['секунду', 'секунды', 'секунд'])}`;
  }
  const minutes = Math.ceil(seconds / 60);
  return `${String(minutes)} ${plural(minutes, ['минуту', 'минуты', 'минут'])}`;
}

/**
 * Общие тексты для ошибок, которые не зависят от экрана. Тексты по кодам конкретных операций
 * (INVALID_CREDENTIALS, RECIPIENT_NOT_FOUND и т. п.) задаёт сам экран. Сообщение сервера не показывается.
 */
export function describeApiError(error: unknown): string {
  if (error instanceof NetworkError) {
    return 'Нет связи с сервером. Проверьте подключение и повторите.';
  }
  if (error instanceof ApiError) {
    if (error.code === 'RATE_LIMITED' || error.status === 429) {
      return error.retryAfter === undefined
        ? 'Слишком много запросов. Повторите позже.'
        : `Слишком много запросов. Повторите через ${formatWait(error.retryAfter)}.`;
    }
    if (error.code === 'UNAUTHORIZED' || error.code === 'INVALID_REFRESH_TOKEN') {
      return 'Сессия истекла. Войдите снова.';
    }
    if (error.code === 'FORBIDDEN') {
      return 'Нет доступа к этим данным.';
    }
    if (error.status >= 500) {
      return 'Сервис временно недоступен. Повторите попытку.';
    }
  }
  return 'Не удалось выполнить запрос. Повторите попытку.';
}
