import { evaluateInline, evaluateStringCompilation, inspectPolicy, evaluateExternal, type Decision }
  from '@akito_tsukahara/csp-inspector'

const policy = "default-src 'self'"
const decision: Decision = evaluateInline(policy, { kind: 'SCRIPT_ELEMENT', text: 'run()' })
if (decision.verdict !== 'BLOCKED') throw Error('unexpected inline verdict')
evaluateStringCompilation(policy, true)
evaluateExternal(policy, { kind: 'CONNECT', literal: 'https://example.test/' })
for (const finding of inspectPolicy(policy)) {
  if (finding.range) policy.slice(...finding.range)
}
// @ts-expect-error Unknown kinds must not type-check.
if (false) evaluateInline(policy, { kind: 'SCRIPT' })
