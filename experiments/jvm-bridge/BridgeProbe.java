import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

class BridgeProbe {
    private static native int nativeProbe(int dynamic);

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        System.load(args[0]);
        if (nativeProbe(0) != 1 || nativeProbe(1) != 2) {
            throw new IllegalStateException("Unexpected JNI result");
        }
        printTime("JNI load and first requests", System.nanoTime() - start);
        measure("JNI", 125_000, BridgeProbe::nativeProbe);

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
