package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import es.udc.gac.fastmpj.runtime.FMPJConfig;

/** The settings of a daemon server. The times are in milliseconds here so that the tests can make them small. */
public final class ServerOptions
{
    /** The most connections that can be in the handshake at the same time. */
    public static final int MAX_HANDSHAKES = 16;

    private int port = 0;
    private String bind = "";
    private int timeoutMillis = 5000;
    private int heartbeatMillis = 15000;
    private int maxConnections = 256;
    private int maxHandshakes = MAX_HANDSHAKES;
    private String productVersion = "unknown";
    private long claimMillis = 0;

    /** The settings of the configuration, listening on the given port. */
    public static ServerOptions from(FMPJConfig config, int port, String productVersion)
    {
        return new ServerOptions().port(port).bind(config.daemonBind()).timeoutMillis(config.daemonTimeout() * 1000)
                .heartbeatMillis(config.heartbeatInterval() * 1000).maxConnections(config.daemonMaxConnections()).productVersion(productVersion);
    }

    /** 0 lets the system choose. */
    public ServerOptions port(int port)
    {
        this.port = port;
        return this;
    }

    /**
     * How long a daemon waits for a client that it accepts (one that knows its secret) before it stops itself; 0, the default, waits for ever. A daemon that
     * is started on another machine by a command that then cannot reach it (a firewall, a name that resolves to another network) would be running there
     * with nobody to stop it.
     */
    public ServerOptions claimMillis(long claimMillis)
    {
        this.claimMillis = claimMillis;
        return this;
    }

    /** An address or the name of an interface; empty for all of them. */
    public ServerOptions bind(String bind)
    {
        this.bind = bind;
        return this;
    }

    public ServerOptions timeoutMillis(int timeoutMillis)
    {
        this.timeoutMillis = timeoutMillis;
        return this;
    }

    public ServerOptions heartbeatMillis(int heartbeatMillis)
    {
        this.heartbeatMillis = heartbeatMillis;
        return this;
    }

    public ServerOptions maxConnections(int maxConnections)
    {
        this.maxConnections = maxConnections;
        return this;
    }

    public ServerOptions maxHandshakes(int maxHandshakes)
    {
        this.maxHandshakes = maxHandshakes;
        return this;
    }

    public ServerOptions productVersion(String productVersion)
    {
        this.productVersion = productVersion;
        return this;
    }

    long claimMillis()
    {
        return claimMillis;
    }

    int port()
    {
        return port;
    }

    String bind()
    {
        return bind;
    }

    int timeoutMillis()
    {
        return timeoutMillis;
    }

    int heartbeatMillis()
    {
        return heartbeatMillis;
    }

    /** A connection that has been silent for this long is given up. */
    int silenceLimitMillis()
    {
        return FMPJConfig.HEARTBEATS_BEFORE_LOSS * heartbeatMillis;
    }

    int maxConnections()
    {
        return maxConnections;
    }

    int maxHandshakes()
    {
        return maxHandshakes;
    }

    String productVersion()
    {
        return productVersion;
    }
}
