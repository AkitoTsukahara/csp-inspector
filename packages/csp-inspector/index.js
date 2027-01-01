import { readFileSync } from 'node:fs'
import { createHash } from 'node:crypto'

const binary = readFileSync(new URL('./csp.wasm', import.meta.url))
const wasm = new WebAssembly.Instance(new WebAssembly.Module(binary)).exports
const encoder = new TextEncoder()
const decoder = new TextDecoder('utf-8', { fatal: true })

function string(value) {
  if (typeof value !== 'string' || value.includes('\0') || !value.isWellFormed()) {
    throw new TypeError('Expected Unicode text without NUL')
  }
  if (value.length > 1048576) throw new RangeError('Input too large')
  return value
}

function flag(value = false) {
  if (typeof value !== 'boolean') throw new TypeError('Expected a boolean')
  return value ? '1' : '0'
}

function call(policy, ...args) {
  if (string(policy).length > 65536) throw new RangeError('Policy too large')
  const input = encoder.encode([policy, ...args].join('\0'))
  const ptr = wasm.csp_prepare(input.length)
  if (!ptr) throw new RangeError('Input too large')
  new Uint8Array(wasm.memory.buffer, ptr, input.length).set(input)
  const size = wasm.csp_run()
  if (size < 0) throw new TypeError('Invalid CSP policy or observation')
  return decoder.decode(new Uint8Array(wasm.memory.buffer, wasm.csp_result(), size))
}

function decision(value) {
  const [verdict, directive, reason] = value.split('\t')
  return { verdict, directive: directive || null, reason }
}

export function inspectPolicy(policy) {
  const output = call(policy, 'review')
  if (!output) return []
  return output.trimEnd().split('\n').map(line => {
    const [rule, kind, directive, start, end] = line.split('\t')
    return { rule, kind, directive, range: start === undefined ? null : [Number(start), Number(end)] }
  })
}

export function evaluateStringCompilation(policy, dynamic = false) {
  return decision(call(policy, 'compile', flag(dynamic)))
}

export function evaluateInline(policy, { kind, nonce = '', hasNonce, dynamic, text }) {
  const rendered = text === undefined ? '' : string(text).replace(/\r\n?/g, '\n')
  const digests = ['sha256', 'sha384', 'sha512'].map(algorithm =>
    text === undefined || dynamic ? '' : createHash(algorithm).update(rendered).digest('base64'))
  return decision(call(policy, 'inline', string(kind), string(nonce), flag(hasNonce) === '1' || nonce ? '1' : '0',
    flag(dynamic), flag(text !== undefined), rendered, ...digests))
}

const absent = ['', '', '', '', '']
function facts(url) {
  if (!url) return absent
  const credentials = url.username || url.password
  return [url.protocol.slice(0, -1), url.hostname, url.port, url.pathname,
    url.host ? (credentials ? 'au' : 'a') : '-']
}

function parseURL(value, base) {
  try { return new URL(value, base) } catch { return null }
}

// Preserve literal paths for core's checks on ambiguous dot segments and escapes.
// A synthetic base helps parse relative references but must never supply an origin.
function urlFacts(literal, origin) {
  const base = origin === undefined ? null : parseURL(string(origin))
  if (origin !== undefined && (!base || !/^https?:$/.test(base.protocol) ||
      base.username || base.password || base.pathname !== '/' || base.search || base.hash)) {
    throw new TypeError('Expected an HTTP(S) origin')
  }
  const invalid = [...facts(base), ...absent, ...absent]
  if (!literal || /[\s\\]/.test(literal) || literal.startsWith('///')) return invalid
  const absolute = /^[a-z][a-z0-9+.-]*:/i.test(literal)
  const authority = /^(?:[a-z][a-z0-9+.-]*:)?\/\//i.test(literal)
  if (absolute && !authority && /^(https?|wss?):/i.test(literal)) return invalid
  const parsed = parseURL(literal, base?.href ?? 'https://placeholder.invalid/')
  if (!parsed) return invalid
  const raw = facts(parsed)
  if (!absolute) raw[0] = ''
  if (!authority) {
    raw[1] = raw[2] = ''
    raw[4] = '-'
  }
  raw[3] = literal.split(/[?#]/, 1)[0].replace(/^(?:[a-z][a-z0-9+.-]*:)?\/\/[^/]*/i, '')
  return [...facts(base), ...raw, ...(absolute || !base ? absent : facts(parsed))]
}

export function evaluateExternal(policy, {
  kind, literal, origin, nonce = '', hasNonce, hasIntegrity, baseMayDiffer, dynamic, parserInsertedClassic
}) {
  return decision(call(policy, 'external', string(kind), string(literal), string(nonce),
    flag(hasNonce) === '1' || nonce ? '1' : '0', flag(hasIntegrity), flag(baseMayDiffer), flag(dynamic),
    flag(parserInsertedClassic), ...urlFacts(literal, origin)))
}
