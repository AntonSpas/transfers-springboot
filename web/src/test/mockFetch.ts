export interface RecordedRequest {
  url: string;
  method: string;
  headers: Headers;
  body: string;
}

/** Подменный fetch: записывает запросы и отвечает тем, что вернёт `respond`. Сеть не нужна. */
export function createMockFetch(
  respond: (request: RecordedRequest) => Response | Promise<Response>,
) {
  const requests: RecordedRequest[] = [];
  const fetchImpl: typeof fetch = async (input) => {
    const request = new Request(input);
    const recorded: RecordedRequest = {
      url: request.url,
      method: request.method,
      headers: request.headers,
      body: await request.text(),
    };
    requests.push(recorded);
    return respond(recorded);
  };
  return { fetchImpl, requests };
}

/** Ответ с готовым текстом JSON: так в тест попадают числа вроде 1234.50, которые JSON.stringify не сохранит. */
export function jsonText(
  text: string,
  status = 200,
  headers: Record<string, string> = {},
): Response {
  return new Response(text, {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

export function apiErrorResponse(
  status: number,
  code: string,
  extra: { headers?: Record<string, string>; violations?: unknown[] } = {},
): Response {
  return jsonText(
    JSON.stringify({
      timestamp: '2026-12-22T10:00:00Z',
      status,
      code,
      message: `сообщение сервера для ${code}`,
      ...(extra.violations ? { violations: extra.violations } : {}),
    }),
    status,
    extra.headers,
  );
}

/** Пустая страница списка (переводы, операции): для тестов, которым список не важен. */
export const emptyPage = () =>
  jsonText('{"content":[],"page":0,"size":20,"totalElements":0,"totalPages":0}');
