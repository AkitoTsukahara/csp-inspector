import dev.cspinspector.adapter.nativecore.RustBindings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

public class BridgeProbe {
    private static native int nativeProbe(int dynamic);

    public static int nativeEvaluate(byte[] policy, int dynamic) {
        return RustBindings.evaluate(policy, dynamic);
    }

    public static int nativeInline(byte[] request, int flags) {
        return RustBindings.inline(request, flags);
    }

    public static int nativeExternal(byte[] request, int flags) {
        return RustBindings.external(request, flags);
    }

    public static byte[] nativeReview(byte[] policy) {
        return RustBindings.review(policy);
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        System.load(args[0]);
        if (args.length == 2) {
            verifyLibrary(Path.of(args[1]));
            return;
        }
        if (nativeProbe(0) != 1 || nativeProbe(1) != 2) {
            throw new IllegalStateException("Unexpected JNI result");
        }
        printTime("JNI load and first requests", System.nanoTime() - start);
        measure("JNI", 125_000, BridgeProbe::nativeProbe);
        verifyLibrary(Path.of(args[2]));
        byte[] policy = "script-src 'self'".getBytes(StandardCharsets.UTF_8);
        measure("JNI with policy transfer and parse", 25_000, dynamic -> {
            int verdict = (nativeEvaluate(policy, dynamic) >>> 8) & 0xff;
            return verdict;
        });

        start = System.nanoTime();
        try (var worker = new Worker(args[1])) {
            if (worker.call(0) != 1) {
                throw new IllegalStateException("Unexpected worker result");
            }
            printTime("Process start and first request", System.nanoTime() - start);
            measure("Persistent process", 6_000, worker::call);
            worker.verifyExitOnInvalidRequest();
        }
        try (var worker = new Worker(args[1])) {
            if (worker.call(1) != 2) {
                throw new IllegalStateException("Worker restart failed");
            }
        }
        System.out.println("Process failure and explicit restart verified");
    }

    private static void verifyLibrary(Path fixture) throws IOException {
        verifyCorpus(fixture);
        if (nativeInline("script-src-attr 'none'\0".getBytes(StandardCharsets.UTF_8), 1) != 0x04010d) {
            throw new IllegalStateException("Unexpected inline JNI result");
        }
        String external = String.join("\0", "img-src https:", "https://example.test/logo",
                "", "-", "+", "https", "example.test", "", "/logo", "1", "-");
        if (nativeExternal(external.getBytes(StandardCharsets.UTF_8), 2) != 0x08001a) {
            throw new IllegalStateException("Unexpected external JNI result");
        }
        String review = new String(nativeReview("script-src 'unsafe-eval'".getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8);
        if (!review.contains("CSPP003\tREVIEW\tscript-src\t0\t10\n")) {
            throw new IllegalStateException("Unexpected policy review JNI result");
        }
    }

    private static void verifyCorpus(Path fixture) throws IOException {
        var cases = Files.readAllLines(fixture).stream().skip(1).toList();
        String[] directives = {"-", "script-src", "default-src"};
        String[] verdicts = {"ALLOWED", "BLOCKED", "UNKNOWN"};
        String[] reasons = {"NO_DIRECTIVE", "STRING_EVALUATION_ALLOWED",
                "STRING_EVALUATION_BLOCKED", "STRING_EVALUATION", "TRUSTED_TYPES"};
        for (String row : cases) {
            String[] fields = row.split("\t", -1);
            int result = nativeEvaluate(
                    fields[1].getBytes(StandardCharsets.UTF_8),
                    Boolean.parseBoolean(fields[2]) ? 1 : 0);
            if (result < 0 || !directives[result >>> 16].equals(fields[3]) ||
                    !verdicts[(result >>> 8) & 0xff].equals(fields[4]) ||
                    !reasons[result & 0xff].equals(fields[5])) {
                throw new IllegalStateException("JNI decision differs from fixture: " + fields[0]);
            }
        }
        int unicode = nativeEvaluate("default-src 😀;script-src 'none'".getBytes(StandardCharsets.UTF_8), 0);
        if (unicode != 0x10102 ||
                nativeEvaluate(null, 0) != -1 ||
                nativeEvaluate(new byte[65_537], 0) != -1 ||
                nativeEvaluate(new byte[] {(byte) 0xC0}, 0) != -1 ||
                nativeEvaluate("x, y".getBytes(StandardCharsets.UTF_8), 0) != -2) {
            throw new IllegalStateException("JNI input validation or UTF-8 handling diverged");
        }
        System.out.printf("JNI parity: %d common cases, Unicode input, and bounded failures verified%n", cases.size());
    }

    @FunctionalInterface
    private interface Call {
        int run(int dynamic) throws IOException;
    }

    private static void measure(String label, int iterations, Call call) throws IOException {
        run(iterations / 10, call);
        long[] samples = new long[5];
        for (int round = 0; round < samples.length; ++round) {
            long start = System.nanoTime();
            run(iterations, call);
            samples[round] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        System.out.printf("%s median: %.3f us/request%n",
                label, samples[samples.length / 2] / (iterations * 1_000.0));
    }

    private static void run(int iterations, Call call) throws IOException {
        for (int index = 0; index < iterations; ++index) {
            int dynamic = index & 1;
            if (call.run(dynamic) != dynamic + 1) {
                throw new IllegalStateException("Unexpected probe response");
            }
        }
    }

    private static void printTime(String label, long elapsed) {
        System.out.printf("%s: %.3f ms%n", label, elapsed / 1_000_000.0);
    }

    private static final class Worker implements AutoCloseable {
        private final Process process;

        Worker(String executable) throws IOException {
            process = new ProcessBuilder(executable).start();
        }

        int call(int value) throws IOException {
            process.getOutputStream().write(value);
            process.getOutputStream().flush();
            int result = process.getInputStream().read();
            if (result == -1) {
                throw new IOException("Worker closed the response stream");
            }
            return result;
        }

        void verifyExitOnInvalidRequest() throws Exception {
            process.getOutputStream().write(255);
            process.getOutputStream().flush();
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 2 ||
                    process.getInputStream().read() != -1) {
                throw new IllegalStateException("Worker did not reject an invalid request");
            }
        }

        @Override
        public void close() throws Exception {
            try {
                process.getOutputStream().close();
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroy();
                    throw new IOException("Worker did not stop when input closed");
                }
            } finally {
                process.getInputStream().close();
                process.getErrorStream().close();
            }
        }
    }
}
