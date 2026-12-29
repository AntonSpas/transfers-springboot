/** От этой ширины окна (CSS-пиксели) вместо нижней панели показывается боковое меню. */
export const DESKTOP_MIN_WIDTH = 1024;
export const DESKTOP_QUERY = `(min-width: ${String(DESKTOP_MIN_WIDTH)}px)`;

/** Контент не шире этого значения и центрируется на широких экранах. */
export const CONTENT_MAX_WIDTH = 1440;
