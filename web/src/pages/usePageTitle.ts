import { useEffect } from 'react';

/** Заголовок вкладки браузера: «Страница · Transfers». Нужен и экранным читалкам при смене экрана. */
export function usePageTitle(title: string): void {
  useEffect(() => {
    document.title = `${title} · Transfers`;
  }, [title]);
}
