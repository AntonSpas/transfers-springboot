// Выполняется до отрисовки страницы: ставит светлую или тёмную тему, чтобы не было мерцания.
// Ключ и значения те же, что у Mantine (localStorage, 'light' | 'dark' | 'auto').
// Файл внешний, а не встроенный в index.html: так он совместим с будущей политикой CSP (стадия 3).
(function () {
  var scheme = 'auto';
  try {
    var stored = window.localStorage.getItem('mantine-color-scheme-value');
    if (stored === 'light' || stored === 'dark' || stored === 'auto') {
      scheme = stored;
    }
  } catch (e) {
    // localStorage может быть недоступен (приватный режим): остаётся «как в системе»
  }
  var dark =
    scheme === 'dark' ||
    (scheme === 'auto' && window.matchMedia('(prefers-color-scheme: dark)').matches);
  document.documentElement.setAttribute('data-mantine-color-scheme', dark ? 'dark' : 'light');
  // Цвет статус-бара под тему (значения --app-bg из src/theme/tokens.ts)
  var meta = document.querySelector('meta[name="theme-color"]');
  if (meta) {
    meta.setAttribute('content', dark ? '#0B0F14' : '#F3F6F8');
  }
})();
