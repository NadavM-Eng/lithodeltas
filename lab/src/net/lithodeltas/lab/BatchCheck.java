package net.lithodeltas.lab;

import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import net.lithodeltas.delta.DeltaGenerator;
import net.lithodeltas.delta.DeltaSettings;

/**
 * Command-line check: generate many seeds and print how well the rules are met.
 *
 * Usage:
 *     java -cp delta-lab.jar net.lithodeltas.lab.BatchCheck [config] [firstSeed] [count]
 */
public final class BatchCheck {

    /**
     * Not instantiable.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private BatchCheck() {
    }

    /**
     * Run the batch.
     *
     * Args:
     *     args
     *         Optional: config path, first seed, seed count.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Prints statistics to standard output.
     *
     * Raises:
     *     Exception
     *         When the config cannot be read.
     */
    public static void main(
            String[] args
    ) throws Exception {
        Path config = Path.of(args.length > 0 ? args[0] : "config/delta-lab.properties");
        long firstSeed = args.length > 1 ? Long.parseLong(args[1]) : 1;
        int count = args.length > 2 ? Integer.parseInt(args[2]) : 100;

        DeltaGenerator generator = new DeltaGenerator(DeltaSettings.load(config));

        int passedFirst = 0;
        int passedFinal = 0;
        long totalAttempts = 0;
        long totalMillis = 0;

        Map<Object, Integer> outlets = new TreeMap<>();
        Map<String, Integer> failures = new TreeMap<>();

        for (long seed = firstSeed; seed < firstSeed + count; seed++) {
            DeltaGenerator.Result result = generator.generate(seed);

            int attempts = (int) result.report().metrics.get("attempts");

            totalAttempts += attempts;
            totalMillis += result.millis();

            if (result.report().passed()) {
                passedFinal++;

                if (attempts == 1) {
                    passedFirst++;
                }
            } else {
                for (String failure : result.report().failures) {
                    String kind = failure.split(":")[0];
                    failures.merge(kind, 1, Integer::sum);
                }
            }

            outlets.merge(result.report().metrics.get("outlets"), 1, Integer::sum);
        }

        System.out.printf("Seeds: %d%n", count);
        System.out.printf("Passed on first attempt: %d%n", passedFirst);
        System.out.printf("Passed after retries:    %d%n", passedFinal);
        System.out.printf("Average attempts:        %.2f%n", totalAttempts / (double) count);
        System.out.printf("Average time per seed:   %d ms%n", totalMillis / count);
        System.out.println("Outlet counts: " + outlets);
        System.out.println("Failures (final): " + failures);
    }
}
