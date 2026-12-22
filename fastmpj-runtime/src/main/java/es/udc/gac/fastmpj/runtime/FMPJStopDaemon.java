package es.udc.gac.fastmpj.runtime;

import java.net.InetAddress;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;

final class FMPJStopDaemon
{
    static final CommandSpec SPEC = CommandSpec.of("fmpjdexit", "Daemons on this machine", "Stop the FastMPJ daemon of this machine", "[OPTIONS]")
            .option(CommonOptions.port("Options"));

    private FMPJStopDaemon()
    {}

    static int run(CommandLine line) throws Exception
    {
        DaemonConnector connector = new DaemonConnector(FMPJConfig.get());
        int port = CommonOptions.port(line);
        String host = InetAddress.getLocalHost().getHostName();

        System.out.print(host+": Stopping fmpjd on port "+port+"...");

        DaemonOps.Outcome outcome = DaemonOps.stop(connector, host, port);

        switch(outcome.kind)
        {
            case DONE:
                System.out.println("stopped");
                return 0;
            case REFUSED:
                System.out.println("is not possible! (" + outcome.detail + ")");
                return 1;
            default:
                System.out.println("is not possible! (No fmpjd is running on port "+port+")");
                return 1;
        }
    }
}
