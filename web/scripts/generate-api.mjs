// Генерация TypeScript-типов из схем OpenAPI: `npm run api:generate`.
// Схемы лежат в web/openapi/*.json (снимаются с поднятого стенда, см. web/openapi/README.md).
// Результат: src/api/generated/*.ts. Руками эти файлы не правят: меняется схема или этот скрипт.
import { mkdir, writeFile } from 'node:fs/promises';
import ts from 'typescript';
import openapiTS, { astToString } from 'openapi-typescript';

const SERVICES = [
  { name: 'account', schema: 'openapi/account.json', out: 'src/api/generated/account.ts' },
  { name: 'transfer', schema: 'openapi/transfer.json', out: 'src/api/generated/transfer.ts' },
];

/**
 * Денежные поля. В схеме они `number` (так их отдаёт бэкенд, JSON-числом), но в клиенте деньги
 * это строки без арифметики на number (план стадии 2, п. 1). Клиентская обёртка запросов (задача 2.5)
 * превращает такие числа в строки при чтении ответа и обратно в JSON-число при отправке, поэтому
 * сгенерированные типы описывают то, что видит код приложения, а не то, что идёт по сети.
 */
const MONEY_FIELDS = new Set(['amount', 'fee', 'total', 'balance', 'balanceAfter']);

/**
 * Поля, которые бэкенд может прислать как null или не прислать (по AI_CONTEXT.md и описаниям в схемах):
 * у входящих переводов нет комиссии и причины, у возврата нет времени возврата, у пополнения нет перевода,
 * имён сторон нет у переводов без имени и пока перевод в обработке.
 * Остальные поля в ответах считаются обязательными: схемы springdoc не помечают их `required`,
 * и без этой таблицы каждое поле пришлось бы проверять на undefined.
 */
const NULLABLE_FIELDS = {
  TransferResponse: [
    'fee',
    'failureReason',
    'reversedAt',
    'senderName',
    'recipientName',
    'reversibleUntil',
  ],
  TransferListItem: [
    'fee',
    'failureReason',
    'reversedAt',
    'senderName',
    'recipientName',
    'reversibleUntil',
  ],
  RecipientLookupResponse: ['recipientName'],
  TransactionResponse: ['transferId'],
  ApiError: ['violations'],
  FieldViolation: [],
  MeResponse: ['firstName', 'lastName'],
};

const PROPERTY_PATH = /^#\/components\/schemas\/([^/]+)\/([^/]+)$/;
/** Денежный параметр запроса (`?amount=`): тоже строка, чтобы сумма не проходила через number. */
const MONEY_QUERY_PATH = /\/parameters\/query\/amount$/;

function parsePath(path) {
  const match = PROPERTY_PATH.exec(path ?? '');
  return match ? { schema: match[1], property: match[2] } : undefined;
}

const options = {
  // Поля без `required` в схемах springdoc считаются обязательными, исключения перечислены выше.
  propertiesRequiredByDefault: true,
  transform(schemaObject, { path }) {
    const target = parsePath(path);
    const money =
      (target && MONEY_FIELDS.has(target.property)) || MONEY_QUERY_PATH.test(path ?? '');
    if (money && schemaObject.type === 'number') {
      return {
        schema: ts.factory.createKeywordTypeNode(ts.SyntaxKind.StringKeyword),
        questionToken: false,
      };
    }
    return undefined;
  },
  transformProperty(property, _schemaObject, { path }) {
    const target = parsePath(path);
    if (
      !target ||
      !(NULLABLE_FIELDS[target.schema] ?? []).includes(target.property) ||
      !property.type
    ) {
      return undefined;
    }
    const nullable = ts.factory.createUnionTypeNode([
      property.type,
      ts.factory.createLiteralTypeNode(ts.factory.createNull()),
    ]);
    return ts.factory.updatePropertySignature(
      property,
      property.modifiers,
      property.name,
      ts.factory.createToken(ts.SyntaxKind.QuestionToken),
      nullable,
    );
  },
};

const header = (service) => `/**
 * Файл создан командой \`npm run api:generate\` из web/${service.schema}. Руками не править.
 * Отличия от схемы описаны в web/scripts/generate-api.mjs: денежные поля это string, а необязательные
 * и пустые поля перечислены явно.
 */

`;

await mkdir(new URL('../src/api/generated/', import.meta.url), { recursive: true });
for (const service of SERVICES) {
  const ast = await openapiTS(new URL(`../${service.schema}`, import.meta.url), options);
  await writeFile(
    new URL(`../${service.out}`, import.meta.url),
    header(service) + astToString(ast),
  );
  console.log(`${service.schema} -> ${service.out}`);
}
