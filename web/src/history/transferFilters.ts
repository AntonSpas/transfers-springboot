import type { TransferDirectionFilter, TransferStatus } from '../api/transfers';
import { STATUS_LABELS } from './transferRows';

export const DIRECTIONS = [
  { value: 'all', label: 'Все' },
  { value: 'outgoing', label: 'Исходящие' },
  { value: 'incoming', label: 'Входящие' },
] as const;

export const PERIODS = [
  { value: '', label: 'За всё время' },
  { value: '7', label: 'За 7 дней' },
  { value: '30', label: 'За 30 дней' },
  { value: '90', label: 'За 90 дней' },
] as const;

/** Входящие бэкенд показывает только выполненными и возвращёнными. */
export function statusesFor(direction: TransferDirectionFilter): TransferStatus[] {
  return direction === 'incoming'
    ? ['COMPLETED', 'REVERSED']
    : ['COMPLETED', 'PENDING', 'FAILED', 'REVERSED'];
}

export function statusOptions(direction: TransferDirectionFilter) {
  return [
    { value: '', label: 'Любой статус' },
    ...statusesFor(direction).map((value) => ({ value, label: STATUS_LABELS[value] })),
  ];
}

export interface TransferFilters {
  direction: TransferDirectionFilter;
  status: TransferStatus | undefined;
  days: number | undefined;
  page: number;
}

/** Фильтры из адреса. Незнакомые значения отбрасываются: на сервер уходит только допустимое. */
export function readFilters(params: URLSearchParams): TransferFilters {
  const direction =
    DIRECTIONS.find((d) => d.value === params.get('direction'))?.value ?? DIRECTIONS[0].value;
  const status = statusesFor(direction).find((s) => s === params.get('status'));
  const period = PERIODS.find((p) => p.value === params.get('period'))?.value;
  // В адресе страницы считаются с единицы, в API с нуля.
  const page = Number(params.get('page') ?? '1');
  return {
    direction,
    status,
    days: period ? Number(period) : undefined,
    page: Number.isInteger(page) && page > 1 ? page - 1 : 0,
  };
}

export function writeFilters(filters: TransferFilters): Record<string, string> {
  return {
    tab: 'transfers',
    ...(filters.direction === 'all' ? {} : { direction: filters.direction }),
    ...(filters.status ? { status: filters.status } : {}),
    ...(filters.days ? { period: String(filters.days) } : {}),
    ...(filters.page > 0 ? { page: String(filters.page + 1) } : {}),
  };
}
