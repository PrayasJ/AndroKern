package dev.androkern.app.keeprunning;

/** Runs one allow-listed command in the Shizuku user-service process (shell identity). */
interface IShizukuShell {
    /** Transaction code 16777114 is the "destroy" method Shizuku calls when the service is unbound. */
    void destroy() = 16777114;

    /** Returns "<exit code>\n<combined output>", or "-1\nrefused" when the command is not on the allow list. */
    String exec(in String[] argv) = 1;
}
