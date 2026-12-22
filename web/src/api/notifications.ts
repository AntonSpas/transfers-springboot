/**
 * Типы публичного API notification-service (`GET /notifications`). У этого сервиса нет springdoc
 * (решение 119), поэтому типы написаны вручную по AI_CONTEXT.md, раздел 4 и по записям
 * `NotificationResponse` и `PageResponse` в Java-коде. Появится схема, перейдём на генерацию.
 */

export const NOTIFICATION_TYPES = [
  'TRANSFER_COMPLETED',
  'TRANSFER_SENT',
  'TRANSFER_FAILED',
  'TRANSFER_REVERSED',
] as const;

export type NotificationType = (typeof NOTIFICATION_TYPES)[number];

/** Один элемент списка. Текст `message` приходит готовым с бэкенда, клиент его не пересобирает. */
export interface NotificationItem {
  id: string;
  type: NotificationType;
  message: string;
  /** Время создания, ISO-8601 в UTC. */
  createdAt: string;
}

/** Страница уведомлений, новые сверху; формат тот же, что у остальных страниц API. */
export interface NotificationPage {
  content: NotificationItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/** Параметры `GET /notifications`: страница с нуля, размер от 1 до 100. */
export interface NotificationListParams {
  page?: number;
  size?: number;
}
