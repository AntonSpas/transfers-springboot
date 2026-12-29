/** Даты для списков. Сервер отдаёт моменты в UTC, показываются они в часовом поясе устройства. */
const dayFormat = new Intl.DateTimeFormat('ru-RU', { day: 'numeric', month: 'long' });
const dayWithYearFormat = new Intl.DateTimeFormat('ru-RU', {
  day: 'numeric',
  month: 'long',
  year: 'numeric',
});
const timeFormat = new Intl.DateTimeFormat('ru-RU', { hour: '2-digit', minute: '2-digit' });

/** «20 декабря», а для другого года «20 декабря 2025 г.». */
export function formatDay(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  return (date.getFullYear() === now.getFullYear() ? dayFormat : dayWithYearFormat).format(date);
}

/** «14:32». */
export function formatTime(iso: string): string {
  return timeFormat.format(new Date(iso));
}
