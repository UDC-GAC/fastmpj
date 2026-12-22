# Security model of the daemons

This page says what the FastMPJ daemons do, who can talk to them, and what protects you and what does not.
How to set up the secret is in [launchers.md](launchers.md#the-secret); how to report a vulnerability is in
`SECURITY.md`.

## What a daemon does

A daemon (`fmpjd`) listens on a TCP port (`fmpjDaemonPort`, default 11030) and **runs programs**: the command
line, the environment and the working directory of a job arrive in a message, and the daemon starts the
processes with them. That is its purpose, so whoever can give orders to a daemon can run anything that the
user of the daemon can run. Everything in this page follows from that.

A daemon runs as the user who started it and serves only that user. FastMPJ never needs `root`, and you
should not run a daemon as `root`.

## Who can give orders: the shared secret

Each connection starts with a handshake in which the client and the daemon both prove that they know a
**secret** (32 random bytes, a file that only its owner can read, `~/.fastmpj/secret` by default):

- The proofs are HMAC-SHA256 values over fresh random numbers from both sides, so a recorded handshake is
  useless on another connection, and the secret itself never travels.
- The authentication is mutual. A client checks the daemon before it sends anything else, so a program that is
  not the daemon of the user (for example one that took the port) never receives the command line or the
  environment of a job.
- A daemon that rejects a client answers with a generic error and writes the real reason, with the address of
  the client, to its log. It never tells the client which side had the wrong secret.
- Nothing is read from a connection before it is authenticated, every size is checked before it is read or
  allocated, there is no Java serialization, and the number of connections and of connections still in the
  handshake is limited (`fmpjDaemonMaxConnections`, 256, and 16). A client that does not complete the handshake
  in time is dropped (`fmpjDaemonTimeout`).

The exact protocol is documented in the Javadoc of the package `es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol`.

## What it protects

- **Other users, on the same node or on the network, cannot run programs through your daemon**, because they
  cannot read your secret file. Two users who share a node run their own daemons, each with its own secret and
  its own port (`fmpjDaemonPort` or `-port`): a second user's `fmpjd` on a port that the first one uses says
  that a daemon is already running there, but that this user cannot use it, and `fmpjdscan` exits with 3.
- **A fake daemon cannot read a job**, because the client authenticates the daemon first.
- **A lost client does not leave a job running**: both ends send heartbeats, and a daemon that stops hearing
  from its client kills the job (`fmpjHeartbeatInterval`).
- **Secrets stay out of the log**: the values given with `-env` are logged by name only.

## What it does not protect

- **The traffic after the handshake is not encrypted or authenticated**: the output of the ranks and the
  environment of the job can be read, and changed, by anyone who can see or inject packets in the path of
  the connection. The same is true of the messages between the ranks of the job, whatever the device. On a
  network that you do not trust, tunnel the connections (for example `ssh -L`) or keep the cluster network
  private.
- **Anyone who can read your secret file is you**: it gives full control of your daemons and so of your
  account on every node that shares it. The file is created readable by its owner only and a daemon or command
  refuses one that others can read. Keep it out of backups, repositories and shared directories. This also
  means that a home directory shared by NFS is only as safe as that NFS.
- **A root user** on a node can read the secret and anything else of yours there.
- **A denial of service** by someone who can reach the port is limited, not impossible: the limits above keep
  a flood from exhausting the daemon, but it can still be made to refuse new connections for a while.

## Recommendations

- Keep the daemon port (and the device ports) reachable only from the cluster network, with a firewall. A
  daemon has no reason to be on the Internet.
- Set `fmpjDaemonBind` to the address or interface of the network that the nodes use between them, so that
  the daemon does not listen on the others.
- If the secret may have leaked: delete the file, stop the daemons (`fmpjdallexit`) and start them again; the
  next start creates a new secret, which then has to be copied again to the nodes that need a copy.
- Use `fmpjdtrace` to see the jobs that run on your daemons, and `fmpjdkilljobs` to stop them.
- Give the processes only the environment they need: `-env` sends the value to the daemon.
