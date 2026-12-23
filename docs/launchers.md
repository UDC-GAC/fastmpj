# Starting jobs on several nodes

To run on more than one node, FastMPJ needs a **daemon** (`fmpjd`) on each of them. A daemon starts the
processes of your job on its node and sends their output back. The daemons run only for your user and are
stopped when the job ends. How they are started is the *bootstrap method*.

## The commands

| Command | What it does |
|---|---|
| `fmpjrun` | Starts the daemons of the nodes that the job uses with the bootstrap method, runs the job, and stops them. The usual way. |
| `fmpjexec` | Runs a job on daemons that are already running, and leaves them running. |
| `fmpjdboot` | Starts the daemons of the nodes of a host file with the bootstrap method (`-num` limits how many). |
| `fmpjd` | Starts a daemon on this machine, in the background. |
| `fmpjdscan` | Tells whether a daemon is running on a machine (`-host`; exit status 0 if it is, 1 if not). |
| `fmpjdtrace` | Tells which daemons of a host file are running, and lists their jobs. |
| `fmpjdexit`, `fmpjdallexit` | Stop the daemon of this machine, or the daemons of the nodes of a host file. |
| `fmpjdkilljobs` | Kills the jobs that run on the daemons of a host file (`-job <id>` kills one; the ids are in `fmpjdtrace`). |

Every command has `-h`. They are the same on Windows (`bin\*.bat`).

## The host file

The nodes come from a host file (`-hostfile`, alias `-machinefile`): one node per
line as `host` or `host:slots`. Blank lines and lines that start with `#` are skipped, and a node that is
repeated counts as one node with its slots added. A node without slots has `-npernode` slots if you
give it, else one.

```
node01:8
node02:8
# node03 is down
node04:4
```

No command reads a host file that you did not name. Without `-hostfile`, `fmpjrun` and `fmpjexec` run the job
**on this machine alone**, with no daemon, even `fmpjexec`. `fmpjdboot`, `fmpjdallexit`, `fmpjdtrace` and
`fmpjdkilljobs` need `-hostfile` and exit with status 2 if it is missing, except under a job scheduler, where
the nodes come from the allocation.

By default the processes fill each node before moving to the next (`-fill-up`); `-round-robin` deals
them out cyclically. `-display-map` prints where each process goes before the job starts.

`-npernode N` runs at most N processes on each node, and never more than its slots, as `mpirun --map-by ppr:N:node` of Open MPI does
(a node with 4 slots runs 4 processes with `-npernode 8`). Without `-np` the job has as many processes as the nodes can run
(`-npernode 2` on 4 nodes: 8, also under a scheduler, whatever number of tasks the job asked for). With `-np` smaller than that the
nodes are filled in order, so `-np 6 -npernode 4` on 4 nodes puts 4 processes on the first node and 2 on the second; with a larger one
the command stops with an error that says how many slots there are. A job that runs on this machine alone (`smdev`, or no
`-hostfile` and no scheduler) has no nodes to apply it to: it is ignored and the command says so.

Under a job scheduler (SLURM, Grid Engine, PBS/TORQUE) the nodes and their slots come from the
allocation. A `-hostfile` that you give anyway is ignored, and the command says so on its standard error.
`smdev` never uses a host file: it runs on the node where you start it.

## Bootstrap methods

`fmpjBootstrap` in `conf/runtime.properties` chooses the method. The default, `auto`, takes the first that
applies in this order: Grid Engine, PBS/TORQUE, SLURM, WMI, ssh, manual.

| Value | Starts the daemons with | Needs |
|---|---|---|
| `slurm` | the SLURM allocation | the job runs inside `sbatch` or `salloc` (`SLURM_JOB_NODELIST` and `SLURM_TASKS_PER_NODE` are set) |
| `grid_engine` (`ge`) | Grid Engine | a parallel environment (`JOB_ID` and `PE_HOSTFILE` are set) |
| `pbs` (`torque`) | the TM API of PBS/TORQUE | the TM library (`libtorque` or OpenPBS), built with `-DFMPJ_DEVICES=tm` (see [native-build.md](native-build.md)); `PBS_JOBID` and `PBS_NODEFILE` are set |
| `ssh` | ssh | password-less ssh from the launching node to every other node |
| `wmi` | Windows Management Instrumentation | see [Windows](#windows-wmi-and-ssh) |
| `manual` | you, with `fmpjd` on each node | nothing; always available |

With a scheduler you run `fmpjrun` inside the job script, as you would run `mpirun`:

```
#!/bin/bash
#SBATCH -N 4 --ntasks-per-node=8
fmpjrun -np 32 -dev niodev -cp app.jar -class my.App
```

Under SLURM the slots of each node are the ones of `SLURM_TASKS_PER_NODE`, as `srun` and the `mpirun` of Open MPI take them. A
cluster that packs the nodes of an exclusive job can report a distribution that is not the one that the job asked for:
`sbatch -N2 --ntasks-per-node=4 --exclusive` gives `SLURM_TASKS_PER_NODE=7,1`, and `srun` itself warns that it cannot honor the
option; `fmpjrun` then puts 7 processes on one node and 1 on the other, as `mpirun` does. Without `--exclusive`, or with
`--exclusive -m nopack`, SLURM reports the distribution that was asked for. In an allocation like the first one `-npernode` cannot
spread the processes, because a node never runs more processes than its slots: `-np 8 -npernode 4` on `7,1` stops with an error.

FastMPJ does not change the configuration of the machines (it does not open firewall ports or set up
ssh keys for you): the sections below say what each method expects.

### ssh

The launching node must be able to run `ssh <node>` for every node without a password (public key
authentication or an agent), and `ssh` must be in the `PATH`. The runtime starts the ssh commands in
parallel, at most `fmpjMaxParallel` at a time (default 32); lower it on a login node that limits
processes. The first time you connect to a node you may have to accept its host key, so connect once by
hand.

### Environment of the daemons

`fmpjrun` starts no daemons with `-dev smdev`, or without a host file when no job scheduler gives it the nodes:
the ranks then get the environment of your shell. Otherwise it depends on the bootstrap method whether the daemons,
and the ranks that they start, get it:

- `slurm`: the daemons are started with `srun`, so they get the environment of the job. The modules that you
  load in the job script are there.
- `ssh`: only `FMPJ_HOME`, `JAVA_HOME` and `DISPLAY` are set in the command that runs on each node. A variable
  such as `LD_LIBRARY_PATH` in your shell does not reach the daemons.

To set a variable in the ranks, whatever the method, use `-env NAME=value`, once for each variable. `-env NAME`,
without a value, gives the ranks the value that the variable has in the shell that runs the command (as `mpirun -x
NAME`), and is an error if the shell does not have it:

```sh
fmpjrun -np 8 -hostfile hosts -env OMP_NUM_THREADS=4 -env LD_LIBRARY_PATH -class example.Main
```

The value is sent to the daemons over the network without encryption (see [security.md](security.md)). `-env`
sets the variables of the ranks, not those of the daemons, so it does not help a daemon to load a library.

This matters for what the daemons have to load. The most common case is CPU binding: `libjhwloc.so` needs
`libhwloc.so.15`, and if a daemon cannot find it a job with `-cpu-bind core` does not start
(see [native-build.md](native-build.md#notes-on-each-component)). `libjhwloc.so` records the directory of the
hwloc that it was built against, so nothing else is needed if every node has it at that path. If not, put
`libhwloc.so.15` in `$FMPJ_HOME/lib`, next to `libjhwloc.so`, whose directory is searched first.

### manual

Start `fmpjd` on every node yourself, and run jobs with `fmpjexec -hostfile <file>`, which expects the daemons
to be there. With
`fmpjBootstrap=manual`, `fmpjrun` does the same: it starts no daemons.

### Persistent daemons

By default `fmpjrun` starts and stops the daemons for each job, which costs a moment of start-up. To keep
them between jobs, start them once and use `fmpjexec`:

```
fmpjdboot -hostfile machines
fmpjexec -np 16 -hostfile machines -dev niodev -cp app.jar -class my.App
fmpjdallexit -hostfile machines
```

`fmpjdboot` starts the daemons with the configured bootstrap method (ssh on a cluster without a scheduler).

### Windows (WMI and ssh)

**ssh.** Install the OpenSSH Server on every Windows node. If your user is an administrator, uncomment the
`Match Group administrators` lines at the end of `%ProgramData%\ssh\sshd_config` (Windows 11 ships them
commented), or key authentication will be refused. Paths with spaces work.

**WMI.** On every node, in an elevated PowerShell:

```
Enable-NetFirewallRule -DisplayGroup "Windows Management Instrumentation (WMI)"
```

If the nodes are in a workgroup (no domain), UAC is on and you use a local administrator account, also set:

```
New-ItemProperty -Path HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System `
  -Name LocalAccountTokenFilterPolicy -Value 1 -PropertyType DWord -Force
```

Remote WMI needs a log-on with credentials: a session that itself came over the network (an ssh or WinRM
session) fails with error `0x46` when it goes to a second node; a console, an RDP session or a scheduled
task works. If a node does not answer, the error message says which of the two settings above is likely
missing.

## The secret

A daemon runs programs on behalf of whoever talks to it, so it only serves clients that prove they know a
shared **secret**. The secret is a file with 32 random bytes written as 64 hexadecimal digits:

- It is `~/.fastmpj/secret` unless `fmpjSecretFile` in `conf/runtime.properties` says otherwise (a relative
  path is relative to the installation, for example `fmpjSecretFile=conf/secret`).
- The first daemon or command that needs it creates it. Only its owner can read it, and a file that others
  can read is refused.
- With a home directory shared between the nodes (NFS) there is nothing to do.
- **With ssh on Linux** the launching node sends the secret to each daemon through the standard input of the
  ssh command (`fmpjd -secret-stdin`), so the nodes need no copy of it.
- **With SLURM, Grid Engine, PBS/TORQUE, WMI, ssh on Windows and `manual`**, every node needs the same
  file: copy it (`scp ~/.fastmpj/secret node:.fastmpj/secret`, keeping its mode) or put it in a shared
  directory and point `fmpjSecretFile` at it.

If a client and a daemon have different secrets the client refuses the daemon with *the daemon did not
prove that it knows the secret: check that the secret file is the same on both machines* (`fmpjdscan` then
exits with 3). If the secret leaks,
delete the file, stop the daemons and start them again.

The secret authenticates the two ends when a connection opens. The traffic afterwards is not encrypted, so
on a network that you do not trust, tunnel it (for example with an ssh tunnel). See also `fmpjDaemonBind`
below.

## Settings of the daemons

All are in `conf/runtime.properties`; the file is optional and the defaults are in the jar. An invalid
value is an error that names the key and the file.

| Key | Default | Meaning |
|---|---|---|
| `fmpjBootstrap` | `auto` | the bootstrap method (above) |
| `fmpjDaemonPort` | 11030 | TCP port of the daemons (`-port` overrides it); it must be the same on every node |
| `fmpjDaemonBind` | empty (all interfaces) | address or interface where a daemon listens; use it to keep the daemons off a network that the nodes do not use between them |
| `fmpjSecretFile` | `~/.fastmpj/secret` | the shared secret |
| `fmpjDaemonTimeout` | 5 | seconds that a command waits for a daemon, and a daemon for a client |
| `fmpjDaemonClaimTimeout` | 60 | seconds that a daemon that the `ssh` method started waits for a client that knows its secret (the command that started it connects to check it) before it stops itself; a daemon that you start with `fmpjd` waits for ever |
| `fmpjDaemonMaxConnections` | 256 | connections that a daemon serves at once |
| `fmpjMaxParallel` | 32 | nodes that a command works on at the same time |
| `fmpjHeartbeatInterval` | 15 | seconds of silence before a heartbeat; three intervals of silence give up the other end, and the daemon kills the job of a lost client |
| `fmpjDaemonJvmOpts` | `-Xms64M -Xmx512M` | JVM options of the daemons and the commands (not of your processes) |
| `fmpjLogLevel`, `fmpjLogDir` | `off` | log of the runtime (error, warn, info, debug, trace); a bug report needs `debug` |

Allow the daemon port (and the device ports, see [devices.md](devices.md)) between the nodes in the
firewall, and not from outside the cluster.

If a command starts a daemon with `ssh` and then cannot connect to it (the firewall blocks the port on the address that the name of the
node resolves to, for instance, and the nodes have another network that is open), it says `Timeout Exceeded`. The daemon that it started
stops itself after `fmpjDaemonClaimTimeout` seconds, because no client that knows its secret has connected; use in the hostfile the
names or addresses of the network that the daemon port is open on.
