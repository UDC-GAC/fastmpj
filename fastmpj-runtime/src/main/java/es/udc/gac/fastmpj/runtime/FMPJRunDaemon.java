package es.udc.gac.fastmpj.runtime;

import java.net.UnknownHostException;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.OptionSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.ServerOptions;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.SecretStore;

/** {@code fmpjd}: runs a daemon on this machine until it is told to stop. */
final class FMPJRunDaemon
{
    static final CommandSpec SPEC = CommandSpec.of("fmpjd", "Daemons on this machine", "Start a FastMPJ daemon on this machine", "[OPTIONS]")
            .option(CommonOptions.port("Options"))
            .option(OptionSpec.integer("claim-within", "seconds", 1, "Options", "Stop the daemon if no client that knows the secret has connected in this many seconds (the ssh bootstrap method uses it, so that a daemon that its command cannot reach does not stay running); without it the daemon waits for ever"))
            .option(OptionSpec.flag("secret-stdin", "Options", "Read the secret from the first line of the standard input instead of the secret file (the ssh bootstrap method uses it)"))
            .note("The daemon serves the user that owns the secret. It is read from fmpjSecretFile of runtime.properties (default ~/.fastmpj/secret) and created, for the owner only, if there is none.");

    private FMPJRunDaemon(){}

    static int run(CommandLine line) throws Exception
    {
        FMPJConfig config = FMPJConfig.get();
        int port = CommonOptions.port(line);

        /* A secret that cannot be used is reported before the standard streams are closed */
        byte[] secret = line.has("secret-stdin") ? SecretStore.fromStandardInput(System.in) : SecretStore.loadOrCreate(config.secretFile());

        /* The daemon is looked for where this one would listen: with fmpjDaemonBind, another daemon can have the same port at another address */
        String where = config.daemonBind().isEmpty() ? "localhost" : config.daemonBind();
        Probe probe;

        try
        {
            probe = new DaemonConnector(secret, config.daemonTimeout() * 1000, config.heartbeatInterval() * 1000).probe(where, port);
        }
        catch(UnknownHostException e)
        {
            // listen() says what is wrong with the address
            probe = null;
        }

        if(probe != null && probe.status() == Probe.Status.RUNNING)
        {
            System.out.println("A FastMPJ daemon is already running on port "+port);
            return 0;
        }

        if(probe != null && probe.status() == Probe.Status.REFUSED)
        {
            System.out.println("A FastMPJ daemon is already running on port "+port+", but this user cannot use it: " + probe.detail());
            return FMPJRuntimeException.EXIT_FAILURE;
        }

        ServerOptions options = ServerOptions.from(config, port, FMPJRuntimeUtil.version());

        if(line.has("claim-within"))
            options.claimMillis(line.integer("claim-within", 0) * 1000L);

        DaemonServer daemon = new DaemonServer(options, secret, DaemonServer.starters(config));

        /* If the daemon cannot listen, the error has to be shown before the standard streams are closed */
        daemon.listen();

        System.in.close();
        System.err.close();
        System.out.close();
        daemon.serve();
        return 0;
    }
}
