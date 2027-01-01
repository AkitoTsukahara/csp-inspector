import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { evaluateExternal, evaluateInline, evaluateStringCompilation, inspectPolicy }
  from '@akito_tsukahara/csp-inspector'

let count = 0
function cases(name) {
  const lines = readFileSync(process.argv[2] + '/' + name + '.tsv', 'utf8').trimEnd().split(/\r?\n/)
  count += lines.length - 1
  return lines.slice(1).map(line => line.split('\t'))
}
const optional = value => value === '-' ? undefined : value
function check(name, value, [directive, verdict, reason]) {
  assert.deepEqual(value, { verdict, reason, directive: optional(directive) ?? null }, name)
}

for (const [name, policy, dynamic, ...expected] of cases('string-compilation')) {
  check(name, evaluateStringCompilation(policy, dynamic === 'true'), expected)
}
for (const [name, policy, kind, text, nonce, hasNonce, dynamic, ...expected] of cases('inline')) {
  check(name, evaluateInline(policy, {
    kind, text: optional(text), nonce: optional(nonce), hasNonce: hasNonce === 'true', dynamic: dynamic === 'true'
  }), expected)
}
for (const [name, policy, kind, base, literal, , , flags, nonce, ...expected] of cases('external')) {
  const [scheme, host, port] = base.split('|')
  const origin = base === '-' ? undefined : scheme + '://' + host + (port === '-' ? '' : ':' + port)
  const has = flag => flags.split(',').includes(flag)
  check(name, evaluateExternal(policy, {
    kind, literal, origin, nonce: optional(nonce), hasNonce: has('nonce'), hasIntegrity: has('integrity'),
    baseMayDiffer: has('base'), dynamic: has('dynamic'), parserInsertedClassic: has('parser')
  }), expected)
}
for (const [name, policy, expected] of cases('policy-review')) {
  const actual = inspectPolicy(policy).map(f => [f.rule, f.kind, f.directive].join(':')).join(',')
  assert.equal(actual || '-', expected, name)
}
const policy = "default-src 😀;  SCRIPT-SRC 'none'; script-src *"
const duplicate = inspectPolicy(policy).find(f => f.rule === 'CSPP001')
assert.equal(policy.slice(...duplicate.range), 'script-src')
for (const algorithm of ['sha256', 'sha384', 'sha512']) {
  const digest = createHash(algorithm).update('a\nb').digest('base64')
  const result = evaluateInline("script-src '" + algorithm + '-' + digest + "'", {
    kind: 'SCRIPT_ELEMENT', text: 'a\r\nb'
  })
  assert.equal(result.verdict, 'ALLOWED')
}
for (const invalid of ['', "script-src 'self', img-src *", '\0', '\ud800']) {
  assert.throws(() => inspectPolicy(invalid), TypeError)
}
assert.throws(() => evaluateInline(policy, {kind: 'OTHER'}), TypeError)
assert.throws(() => evaluateExternal(policy, {kind: 'SCRIPT', literal: '\0'}), TypeError)
assert.throws(() => evaluateStringCompilation(policy, 'false'), TypeError)
assert.throws(() => inspectPolicy('a'.repeat(65537)), RangeError)
assert.throws(() => evaluateInline(policy, {kind: 'STYLE_ELEMENT', text: 'あ'.repeat(400000)}), RangeError)
assert.equal(evaluateStringCompilation("default-src 'self'").verdict, 'BLOCKED')
console.log(count + ' shared cases passed, including verdict, directive and reason checks')
