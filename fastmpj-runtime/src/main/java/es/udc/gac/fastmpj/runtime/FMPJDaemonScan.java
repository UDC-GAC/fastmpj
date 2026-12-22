package es.udc.gac.fastmpj.runtime;

import java.net.InetAddress;
import java.net.UnknownHostException;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.OptionSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;

final class FMPJDaemonScan
{
    static final CommandSpec SPEC = CommandSpec.of("fmpjdscan", "Daemons on this machine", "Tell whether a FastMPJ daemon is running", "[OPTIONS]")
            .option(OptionSpec.string("host", "host", "Options", "Machine to query (default: this machine)"))
            .option(CommonOptions.port("Options"))
            .note("The exit status answers the question: the daemon is running or it is not. Failing to ask is a different thing.")
            .exitStatus("0 the daemon is running, 1 it is not, 2 usage error, 3 the query failed (for example, unknown host, or a daemon that refuses this user)");

    private FMPJDaemonScan()
    {}

    static int run(CommandLine line) throws Exception
    {
        String host = line.has("host") ? line.value("host") : "localhost";
        DaemonConnector connector = new DaemonConnector(FMPJConfig.get());
        int port = CommonOptions.port(line);

        if(host.equals("localhost"))
            host = InetAddress.getLocalHost().getHostName();

        System.out.print(host+": ");

        try
        {
            Probe probe = connector.probe(host, port);

            switch(probe.status())
            {
                case RUNNING:
                    System.out.println("fmpjd running on port "+port + (probe.detail().isEmpty() ? "" : " (" + probe.detail() + ")"));
                    return 0;
                case REFUSED:
                    System.out.println("fmpjd on port "+port+" refused this client: " + probe.detail());
                    return FMPJConfigException.EXIT_CONFIG;
                default:
                    System.out.println("fmpjd NOT running on port "+port);
                    return 1;
            }
        }
        catch(UnknownHostException e)
        {
            System.out.println("is not possible! (Host "+host+ " is unknown)");
            return FMPJConfigException.EXIT_CONFIG;
        }
    }
}
