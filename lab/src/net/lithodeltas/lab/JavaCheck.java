package net.lithodeltas.lab;

/**
 * Used by run.bat to test whether a java.exe is new enough (17+) to run the lab.
 * If an older Java tries to load this class it fails, and run.bat tries the next Java.
 */
public final class JavaCheck {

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
    private JavaCheck() {
    }

    /**
     * Print the Java version and exit with code 0.
     *
     * Args:
     *     args
     *         Ignored.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Prints one line.
     *
     * Raises:
     *     None
     */
    public static void main(
            String[] args
    ) {
        System.out.println("Java " + Runtime.version() + " OK");
    }
}
