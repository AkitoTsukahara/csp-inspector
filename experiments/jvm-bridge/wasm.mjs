import {readFile} from 'node:fs/promises';
import {performance} from 'node:perf_hooks';

const bytes = await readFile(process.argv[2]);
const start = performance.now();
const {instance} = await WebAssembly.instantiate(bytes);
const evaluate = instance.exports.csp_bridge_probe;
if (evaluate(0) !== 1 || evaluate(1) !== 2) throw new Error('Unexpected Wasm result');
console.log(`Wasm instantiate and first requests (Node): ${(performance.now() - start).toFixed(3)} ms`);

const iterations = 125_000;
function measure(count) {
    for (let index = 0; index < count; ++index) {
        const dynamic = index & 1;
        if (evaluate(dynamic) !== dynamic + 1) throw new Error('Unexpected Wasm result');
    }
}
measure(iterations / 10);
const times = Array.from({length: 5}, () => {
    const start = performance.now();
    measure(iterations);
    return (performance.now() - start) * 1000 / iterations;
}).sort((left, right) => left - right);
console.log(`Wasm median (Node): ${times[2].toFixed(3)} us/request`);
