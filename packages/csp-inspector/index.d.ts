export interface Decision {
  verdict: 'ALLOWED' | 'BLOCKED' | 'UNKNOWN'
  directive: string | null
  reason: string
}
export interface PolicyFinding {
  rule: string
  kind: 'CONFIGURATION' | 'REVIEW' | 'UNKNOWN'
  directive: string
  /** Zero-based UTF-16 offsets in the policy, end exclusive. */
  range: [number, number] | null
}
interface Observation {
  dynamic?: boolean
  nonce?: string
  /** Set for a nonce attribute whose value is unavailable. */
  hasNonce?: boolean
}
export interface InlineObservation extends Observation {
  kind: 'SCRIPT_ELEMENT' | 'SCRIPT_ATTRIBUTE' | 'STYLE_ELEMENT' | 'STYLE_ATTRIBUTE' | 'JAVASCRIPT_URL'
  /** Exact rendered text, omitted if unavailable. */
  text?: string
}
export interface ExternalObservation extends Observation {
  kind: 'SCRIPT' | 'STYLE' | 'IMAGE' | 'FRAME' | 'CONNECT'
  literal: string
  origin?: string
  hasIntegrity?: boolean
  baseMayDiffer?: boolean
  parserInsertedClassic?: boolean
}
export function inspectPolicy(policy: string): PolicyFinding[]
export function evaluateStringCompilation(policy: string, dynamic?: boolean): Decision
export function evaluateInline(policy: string, observation: InlineObservation): Decision
export function evaluateExternal(policy: string, observation: ExternalObservation): Decision
