/**
 * The protocol between the commands of FastMPJ (the clients) and its daemons.
 *
 * <p>A client opens a TCP connection to a daemon, proves that both know a shared secret, and then exchanges frames.
 * A connection serves one job, or one order (a ping, a list of jobs, a stop...). There is no Java serialization anywhere:
 * everything that a daemon reads is checked against a size before it is read or allocated. All numbers are big-endian
 * and signed unless the text says otherwise; a string in the handshake and in error messages is a {@code u16} length and
 * its UTF-8.
 *
 * <h2>Handshake and authentication</h2>
 *
 * <pre>
 * client -&gt; daemon   "FMPC"  u16 version  nonce_c[16]
 * daemon -&gt; client   "FMPD"  u16 version  u8 0  nonce_d[16]  proof_d[32]       (the daemon accepts)
 *                    "FMPD"  u16 version  u8 1  u8 code  string message      (the daemon refuses)
 * client -&gt; daemon   proof_c[32]  and, right behind it and in the same packet, the first frame
 *
 * proof_d = HMAC-SHA256(secret, "FMPD" | nonce_c | nonce_d)
 * proof_c = HMAC-SHA256(secret, "FMPC" | nonce_d | nonce_c)
 * </pre>
 *
 * The secret is 32 random bytes ({@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.SecretStore}). Authentication is
 * mutual: the client checks {@code proof_d} before it sends anything else, so a program that is not the daemon of the user
 * never gets the command line or the environment of a job; the daemon checks {@code proof_c} before it reads a frame. The
 * magic of each side is part of what is signed, so the proof of one direction is worthless in the other, and the nonces
 * make a recorded proof worthless on another connection. The proofs are compared in constant time. A daemon that
 * refuses a proof answers with a generic error frame ({@code AUTH}) and writes the real reason, with the address of the
 * client, to its log; it never says whether the client or the daemon had the wrong secret.
 *
 * <p>The magic of each side also tells apart a daemon from the client itself: TCP can connect a socket to itself, and a
 * client that reads {@code "FMPC"} where it expects {@code "FMPD"} knows that nobody is listening.
 *
 * <p><b>What this does not do:</b> the secret authenticates the two ends when the connection is opened. The traffic after
 * that (the output of the ranks, the environment of the job) is neither encrypted nor authenticated frame by frame, which
 * is the same trust that MPI traffic between the ranks has. Anyone who can inject packets in the path of an open
 * connection can read it and change it. Tunnel the connection (for instance with {@code ssh -L}) if the network is not trusted.
 *
 * <h2>Versions</h2>
 *
 * {@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol#VERSION} is a number of its own, not the release of
 * FastMPJ. A daemon only talks to a client of the same version: otherwise it answers with the refusal above ({@code VERSION},
 * with its version and the release of FastMPJ in the message) and closes. The two first messages and the refusal never change,
 * so that a client of any version can tell why it was refused.
 *
 * <h2>Frames</h2>
 *
 * After the handshake every message is {@code u8 type, u32 length, payload}. A payload is at most
 * {@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol#MAX_PAYLOAD} (1 MiB), and each type has the sizes that it
 * allows ({@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType}); a header that breaks either rule is answered with an error
 * frame and the connection is closed, before the payload is read.
 *
 * <table>
 * <caption>Frames</caption>
 * <tr><th>type</th><th>from</th><th>payload</th><th>meaning</th></tr>
 * <tr><td>0x01 StartJob</td><td>client</td><td>{@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec}</td><td>run these ranks of a job</td></tr>
 * <tr><td>0x02 CancelJob</td><td>client</td><td>u64 job</td><td>stop the job of this connection</td></tr>
 * <tr><td>0x03 Kill</td><td>client</td><td>u64 job (0 = all)</td><td>stop a job of any connection, or all</td></tr>
 * <tr><td>0x04 Ping</td><td>client</td><td>-</td><td>is there a daemon</td></tr>
 * <tr><td>0x05 Stop</td><td>client</td><td>-</td><td>stop the daemon</td></tr>
 * <tr><td>0x06 ListJobs</td><td>client</td><td>-</td><td>the jobs that are running</td></tr>
 * <tr><td>0x07 Heartbeat</td><td>both</td><td>-</td><td>I am here (see below)</td></tr>
 * <tr><td>0x81 JobAccepted</td><td>daemon</td><td>u64 job</td><td>the id that the daemon gave the job</td></tr>
 * <tr><td>0x82 RankOutput</td><td>daemon</td><td>i32 rank, bytes</td><td>output of a rank (standard output and error, as the OS mixes them)</td></tr>
 * <tr><td>0x83 RankExited</td><td>daemon</td><td>i32 rank, i32 exit code, i64 ms</td><td>a rank ended; ms since the start of the job, measured by the daemon</td></tr>
 * <tr><td>0x84 JobFinished</td><td>daemon</td><td>-</td><td>every rank of this daemon has ended and its output has been sent</td></tr>
 * <tr><td>0x85 Error</td><td>daemon</td><td>u8 code, string message</td><td>the daemon does not go on</td></tr>
 * <tr><td>0x86 Pong</td><td>daemon</td><td>-</td><td>answer to Ping</td></tr>
 * <tr><td>0x87 Jobs</td><td>daemon</td><td>u32 count, jobs</td><td>answer to ListJobs</td></tr>
 * <tr><td>0x88 Done</td><td>daemon</td><td>u32 count</td><td>answer to Kill (the jobs killed) and to Stop (0)</td></tr>
 * </table>
 *
 * The output of a rank is always sent before its {@code RankExited}, so a message about the end of a rank never overtakes
 * what the rank printed. {@code RankOutput} carries blocks of up to 64 KiB with many lines each: a line of output does not
 * cost a frame, and the writer flushes when a block is full or when the output has paused.
 *
 * <h2>Errors</h2>
 *
 * {@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode}: {@code AUTH} (1), {@code VERSION} (2), {@code BUSY} (3, a limit of
 * the daemon), {@code MALFORMED} (4, a magic, a type, a size or a payload that is not valid), {@code TOO_LARGE} (5),
 * {@code UNSUPPORTED} (6, a valid order that this daemon does not carry out) and {@code TIMEOUT} (7). A code that is not
 * in the table of the reader is still a refusal.
 *
 * <h2>Limits, timeouts and heartbeats</h2>
 *
 * A daemon serves each connection in a thread of its own, with a limit of connections and a smaller one for those that are
 * still in the handshake, which a handshake that takes longer than the timeout leaves. Once a job is running, each end
 * sends a {@code Heartbeat} when it has sent nothing for one interval, and the other end gives it up for lost when it has
 * received nothing, of any kind, for three intervals: the daemon then cancels the job, and the client ends with an error. A
 * process that dies is noticed at once, because the operating system closes its connections; the heartbeat is for a machine
 * or a network that stops without saying anything.
 */
package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;
