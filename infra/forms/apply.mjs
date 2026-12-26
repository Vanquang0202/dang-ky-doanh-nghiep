import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { isDeepStrictEqual } from 'node:util';

const mode = process.argv[2] || '--check';
if (!['--check', '--publish'].includes(mode))
  throw new Error('Dùng --check hoặc --publish.');

const base = (process.env.OFFICER_API_URL || 'http://127.0.0.1:18181').replace(/\/$/, '') + '/api/v1';
const login = process.env.FORM_MANAGER_LOGIN;
const password = process.env.FORM_MANAGER_PASSWORD;
if (!login || !password) throw new Error('Thiếu FORM_MANAGER_LOGIN hoặc FORM_MANAGER_PASSWORD.');

async function api(path, token, method = 'GET', body, etag) {
  const headers = token ? { Authorization: `Bearer ${token}` } : {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (etag) headers['If-Match'] = etag;
  const response = await fetch(base + path, { method, headers,
    body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(30000) });
  const raw = await response.text();
  let data;
  try { data = raw ? JSON.parse(raw) : null; }
  catch { throw new Error(`${method} ${path}: response không phải JSON, HTTP ${response.status}`); }
  if (!response.ok) throw new Error(`${method} ${path}: HTTP ${response.status}, ${data?.code || 'UNKNOWN'}`);
  return { data, etag: response.headers.get('etag') };
}

const auth = await api('/auth/login', null, 'POST', { login, password });
const token = auth.data.accessToken;
assert.ok(token, 'Officer API không trả accessToken.');
const catalog = (await api('/document-types', token)).data.items;
const typeIds = new Map(catalog.map(item => [item.code, item.id]));
const typeCodes = new Map(catalog.map(item => [item.id, item.code]));
const codes = ['P01', 'P02', 'P03', 'P04', 'P05'];
const pending = [];

function comparable(config) {
  return { sourceRef: config.sourceRef, schemaJson: config.schemaJson,
    documents: config.documents.map(document => ({ ...document }))
      .sort((a, b) => a.typeCode.localeCompare(b.typeCode)) };
}

for (const code of codes) {
  const config = JSON.parse(readFileSync(new URL(`./config/${code}.json`, import.meta.url), 'utf8'));
  if (config.procedureCode !== code || config.purpose !== 'demo-local' || !config.sourceRef ||
      !Array.isArray(config.schemaJson?.components) || !Array.isArray(config.documents))
    throw new Error(`${code}: cấu hình thiếu hoặc sai cấu trúc.`);
  const used = new Set();
  for (const document of config.documents) {
    if (!typeIds.has(document.typeCode) || used.has(document.typeCode))
      throw new Error(`${code}: typeCode không có trong migration hoặc bị trùng: ${document.typeCode}`);
    used.add(document.typeCode);
  }
  const revisions = (await api(`/procedures/${code}/schemas`, token)).data;
  if (revisions.published) {
    const detail = (await api(`/schemas/${revisions.published.id}`, token)).data;
    const actual = comparable({ sourceRef: detail.sourceRef, schemaJson: detail.schemaJson,
      documents: detail.documents.map(({ typeId, ...document }) => ({
        typeCode: typeCodes.get(typeId), ...document })) });
    if (!isDeepStrictEqual(actual, comparable(config)))
      throw new Error(`${code}: đã có bản PUBLISHED khác cấu hình demo. Không ghi đè; kiểm tra thủ công.`);
    console.log(`${code}: đã PUBLISHED cùng cấu hình (v${detail.revisionNo}), bỏ qua.`);
    continue;
  }
  pending.push({ code, config });
  console.log(`${code}: chưa PUBLISHED, ${mode === '--check' ? 'sẽ tạo bản demo' : 'sẵn sàng tạo bản demo'}.`);
}

if (mode === '--publish') {
  for (const { code, config } of pending) {
    const created = await api(`/procedures/${code}/schemas`, token, 'POST', {});
    const id = created.data.id;
    console.log(`${code}: tạo DRAFT ${id}.`);
    const saved = await api(`/schemas/${id}`, token, 'PUT', {
      sourceRef: config.sourceRef, schemaJson: config.schemaJson,
      documents: config.documents.map(({ typeCode, ...document }) => ({
        typeId: typeIds.get(typeCode), ...document }))
    }, created.etag);
    await api(`/schemas/${id}/publish`, token, 'POST',
      { expectedPublishedId: null }, saved.etag);
    const published = (await api(`/procedures/${code}/schemas`, token)).data.published;
    if (published?.id !== id) throw new Error(`${code}: publish chưa được xác nhận; kiểm tra DRAFT ${id}.`);
    console.log(`${code}: PUBLISHED v${published.revisionNo}.`);
  }
}
