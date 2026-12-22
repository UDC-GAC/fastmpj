package es.udc.gac.fastmpj.it.mpi.env;

import java.util.logging.Level;
import java.util.logging.Logger;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * The ranks configure java.util.logging for FastMPJ ({@code -Djava.util.logging.config.class}), and that must not
 * change what the application sees of its own logging: the default configuration of the JDK still holds for every
 * logger that is not FastMPJ's (a root logger that writes at INFO to the console), while the loggers of FastMPJ
 * follow {@code fmpjLogLevel}, which is off in this run.
 */
@MpiProgram(np = {1, 2})
public class LoggingOfTheUser
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        Logger root = Logger.getLogger("");

        Check.that(root.getHandlers().length > 0, "the root logger has no handler, so the application's own log would be lost");
        Check.equal(Level.INFO, root.getLevel(), "the level of the root logger");
        Check.that(Logger.getLogger("user.app").isLoggable(Level.INFO), "an INFO record of the application is not loggable");
        Check.that(System.getLogger("user.app").isLoggable(System.Logger.Level.INFO), "an INFO record of the application through System.Logger is not loggable");

        Check.equal(Level.OFF, Logger.getLogger("es.udc.gac.fastmpj").getLevel(), "the level of the loggers of FastMPJ while the log is off");
        Check.equal(Level.OFF, Logger.getLogger("mpi").getLevel(), "the level of the loggers of mpi while the log is off");

        Check.done();
        MPI.Finalize();
    }
}
