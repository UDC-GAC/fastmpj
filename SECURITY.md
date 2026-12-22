# Security policy

## Supported versions

Security fixes are made for the latest release of FastMPJ (2.x). Older versions, and 1.0_7 in particular, are not
supported: the daemons of 1.0_7 have no authentication and run any command that they are sent, which is why the
protocol was replaced in 2.0.0.

## Reporting a vulnerability

**Please do not report a vulnerability in a public issue or pull request.** Write to
**roberto.rey.exposito@udc.es** with:

- the version of FastMPJ (`fmpjrun -v`), the Java version and the operating system;
- what you found and what it allows an attacker to do;
- the steps to reproduce it, or a proof of concept;
- whether you have told anyone else.

We will read the report, tell you what we think of it, and work with you on a fix and on when to publish it. Please
give us time to fix the problem before you make it public.

## What counts

The part of FastMPJ that is exposed is the **daemon** (`fmpjd`): it listens on a TCP port and runs programs for
whoever proves that they know its secret. [docs/security.md](docs/security.md) describes what it protects and what it
does not. In scope, for example: a way to give orders to a daemon, or to read a job, without the secret; a way to make
a daemon run something else than what an authenticated client asked; a way to read or change the secret or the
files of another user through FastMPJ; a crash or a resource exhaustion of a daemon that the documented limits should
have stopped.

Documented limits are not vulnerabilities, but we want to hear if you think that they should change: the traffic
after the handshake (the output of the ranks, the messages between the ranks) is not encrypted, and anyone who can
read your secret file controls your daemons.

For a problem in a library that FastMPJ uses (Java, hwloc, an MPI library, the RDMA libraries), please report it to
that project.
