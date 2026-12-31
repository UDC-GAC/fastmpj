# Communication devices

A device is the layer that moves the messages between the processes of a job. You choose it with
`-dev` (`fmpjrun -np 4 -dev smdev ...`); the default is `niodev`. The device does not change what a program
can do: every program written against the `mpi` package runs on any of them. A name that is not in the
installation (a typo, or `iodev`, which has been removed) is an error that says which devices there are.

| Device | Use it when | Native code | Where the ranks run |
|---|---|---|---|
| [`niodev`](#niodev) | Ethernet or any TCP/IP network; the default | no | one JVM per process, on any node |
| [`smdev`](#smdev) | all the processes are in one node | no | threads of one JVM |
| [`mpidev`](#mpidev) | the system already has a tuned MPI library | yes | one JVM per process, started by `mpirun` |
| [`ibvdev`](#ibvdev) | InfiniBand, iWARP or RoCE | yes | one JVM per process, on any node |

`mxdev`, `mxmdev`, `psmdev` and `ugnidev` (Myrinet Express, Mellanox MXM, PSM and Cray uGNI) are legacy:
they are in the source tree and are built on request (see [native-build.md](native-build.md)), but they
are not maintained. A known limitation of `mxdev`: `Probe` and `Iprobe` report 0 as the number of objects
of a message of Java objects, as `mpidev` does (see [mpidev](#mpidev)).

Two options of `fmpjrun` apply to the devices that use the network:

- `-dport <port>` is the first TCP port that the device uses (default 20000). `niodev` listens on two
  consecutive ports for each process of a node (three processes on one node use six ports, from `-dport`
  up), so those ports have to be free on every node.
- `-psl <bytes>` is the protocol switch limit: the message size above which the device
  changes from the eager protocol (the data goes with the message) to the rendezvous protocol (sender and
  receiver agree before the data moves). `niodev`, `smdev` and `ibvdev` take it. Each device has its own
  default: 8192 bytes in `smdev`, and 65536 in `niodev` and `ibvdev`. For `ibvdev` it
  is the value of `IBVX_RNDV_THRESHOLD` (see [ibvx.md](ibvx.md)), so with the default of `-psl` the threshold
  is 64 KiB, not the 32 KiB that IBVX has when it is used on its own; `ibvdev` accepts from 24 bytes to
  256 KiB (the range of IBVX), and a value outside it is changed to the nearest limit with a warning, so the
  device and IBVX always use the same threshold. The value is checked once, when the
  device starts: it has to be at least 1 byte and at most 1 GiB (`DeviceUtil.MAX_PSL`), and a device whose
  buffers need a narrower range says so; a value outside the range of the device is changed to the nearest
  limit, and the first process writes a warning on its standard error (and in the log, if it is on). `niodev`
  and `smdev` have no limits of their own, so a very small value
  only sends almost every message with the rendezvous protocol.

## niodev

Java NIO sockets. It needs nothing but a network where the nodes can open TCP connections to each other
on the device ports.

```
fmpjrun -np 16 -npernode 4 -hostfile machines -dev niodev -cp app.jar -class my.App
```

Settings are in `conf/niodev.properties`; the file is optional and the defaults are in the jar:

| Key | Default | Meaning |
|---|---|---|
| `SO_SNDBUF` | 0 | size in bytes of the send buffer of the sockets; 0 leaves it to the operating system |
| `SO_RCVBUF` | 0 | size in bytes of the receive buffer of the sockets; 0 leaves it to the operating system |
| `CONNECT_TIMEOUT` | 300 | seconds that `MPI.Init` waits for the connections with all the other processes; then it fails and says which one is missing |
| `PROGRESS_DRIVER` | true | the thread that waits for a request reads the network itself; `false` leaves all the reading to the selector thread |
| `SPIN_TIME_US` | 0 | microseconds that the thread that waits for a request keeps polling before it blocks; 0 never polls |

**Network.** On a node with several networks, the names of the nodes choose the one that is used: each process
listens on the address of the name of its node, and connects to the others by the names of theirs. The names are
those of the host file or, under a job scheduler, those that the scheduler gives. The local address and port of a
connection are left to the operating system.

**Socket buffers.** With 0 the operating system sizes the buffers as the traffic needs. A value of 8192 or more
fixes the buffer for the life of the socket: the operating system stops growing it, and limits it to
`net.core.wmem_max` and `net.core.rmem_max` on Linux (which also doubles the value for its own bookkeeping, so with
both limits at 212992 a request of 524288 or of 4194304 ends in a buffer of 425984 bytes). Asking for a size is
for a network that needs a fixed one. A value that is not a number or is under 8192 is ignored, with a warning in
the log, and the buffer is left to the operating system.

**Progress.** The device has a selector thread that reads the network. With `PROGRESS_DRIVER=true` (the default), the
thread of a rank that waits for a request to complete (`Wait`, a blocking `Recv`, a blocking `Send` that waits for the
receiver) reads and processes the incoming messages itself until its request completes, and the selector thread steps
aside while it does; this is what MPI libraries without a network thread do. A message then costs one wake-up of a
thread less than when the selector thread reads it and wakes the waiting thread up. On 10 GbE between two nodes the
one-way time of an 8 B message goes from about 57 us to about 47 us, with the same CPU. The calls that poll (`Test`,
`Testany`, `Waitall`, `Waitany`, `Waitsome`, `Iprobe` and `Probe`) make a pass of progress that does not block when
nobody else is selecting. If several threads of a rank wait at the same time one of them reads, and hands the role
over when it leaves. A failure while a thread reads aborts the rank, as a failure of the selector thread does.
`PROGRESS_DRIVER=false` keeps the previous behaviour.

**Polling.** A rank that waits for a message normally sleeps, and the wake-up costs tens of microseconds on a
node whose cores go to deep idle states. With `SPIN_TIME_US` above 0, the thread that waits for a request to
complete (a receive, or a send that waits for the receiver) keeps polling for that long before it sleeps: it
polls the network when `PROGRESS_DRIVER` is true and the completion of the request when it is false. The selector
thread always blocks. The price is processor time: while a rank waits, its thread keeps a processor busy, so a window
longer than the usual wait is spent for nothing and one shorter than it does not help. It does nothing for a program
that computes for longer than `SPIN_TIME_US` between messages, since then the thread sleeps as before. What was
measured on 10 GbE between two nodes (the default stays 0):

- A ping-pong of 8 B messages takes about 27 us one way with 300 or 1000 and the progress driver (about 37 us with
  `PROGRESS_DRIVER=false` and 1000), against about 47 us without polling.
- `Alltoall` among 20 ranks (10 per node) of 1 B to 4 KiB messages takes 29 to 38% less time with 300 than with the
  driver off and no polling, and 35 to 40% less with 1000. A window of 100 us did not help: it is shorter than the wait.
- NPB CG class B with 8 ranks per node takes 4% less time with the driver alone, 12% less with 300 and 15% less with
  1000, compared with `PROGRESS_DRIVER=false` and no polling (6% and 10% more processor time); NPB FT does not change.
- A halo exchange (`Irecv`, `Isend`, `Waitall`) among 20 ranks takes 12 to 17% less time for messages up to 512 B.

300 gave most of the gain of 1000 with less processor time wasted on long waits.

The device does not poll if the node runs more than half as many ranks as it has processors, and says so in the
log (`fmpjLogLevel=info`): "Polling disabled, the node has more than half as many ranks as processors". The rest of
the node needs processors too (the network processing of the operating system, the compiler and the collector of
the JVM): NPB CG with 16 ranks per node on 20 processors ran 11% slower with 300 and 32% slower with 1000 than with the
driver and no polling, and used 18% and 41% more processor time.

## smdev

Shared memory. The processes of the job are threads of one JVM. It needs no network and no native code,
and it cannot span nodes: it always runs on the node where `fmpjrun` is started and a host file is
ignored. `-tag-output` does not work with it, because all the ranks share one output.

```
fmpjrun -np 8 -dev smdev -cp app.jar -class my.App
```

Because all the ranks live in one JVM, they share its heap: give it enough memory (`-Xmx` before `-class`,
see [JVM options](#jvm-options)).

A message of up to `-psl` bytes (8192 by default, see the options at the top of this page) is sent eagerly: the device copies
it and the send is complete at once, whether or not the receive has been posted. A longer one is sent with the rendezvous
protocol and the send completes when the receiver takes it.

An eager message that arrives before its receive is copied twice, so a larger limit makes most of the collectives slower.
`Allreduce` and `Reduce` of 12 to 64 KiB with few processes can be the exception: if a program depends on them, try
`-psl 65536`, which was the default up to FastMPJ 2.0.

## mpidev

A bridge to a native MPI library. It is built and tested with Open MPI. The MPI library does the communication and starts the processes, so a job is
launched with `mpirun` and `fmpjrun-ext`, not with `fmpjrun`:

```
mpirun -np 4 fmpjrun-ext -spawner mpi -dev mpidev -cp app.jar -class my.App
```

Build the native components first (`-DFMPJ_DEVICES="mpi;mpi_spawner"`, see [native-build.md](native-build.md)).
Under Cray ALPS (legacy) the launcher is `aprun`, with `-spawner alps`.

Differences from the other devices that a program or a user can notice:

- **Contexts.** If you use the device layer directly (`Device.createContext`), every process of a context
  has to create it before the first message. Programs written against the `mpi` package never see this.
- **Probe.** The number of objects of a message that was probed (`Probe`, `Iprobe`) is not known and is
  reported as 0. Only messages of Java objects are affected.
- **Non-blocking operations copy the data**: a send when it is posted and a receive when it completes,
  because MPI keeps using the memory after the call returns and Java may move the array.
- **A message longer than the receive buffer** is an error, as in the other devices, but Open MPI with the PML
  ob1 writes the whole message past the end of the buffer if it is large. The device avoids it, and for that a
  non-blocking receive with ob1 gives up the direct copy from the memory of the sender, which makes it slower for messages
  of 8 KiB or more (up to 45% within a node, and almost three times with several messages of 1 MiB at once over InfiniBand).
  UCX, the PML that Open MPI chooses on InfiniBand, does not have this problem and nothing changes with it. The fix of
  Open MPI is [open-mpi/ompi#14788](https://github.com/open-mpi/ompi/pull/14788), which had not been merged in December 2026.
- Open MPI's UCX component installs a signal handler that interferes with the JVM; `fmpjrun-ext` sets
  `UCX_ERROR_SIGNALS=` (empty) unless you have defined it.
- **The tags of the MPI.** The contexts of the device are communicators of the MPI, which it creates with
  `MPI_Comm_create_group` with the number of the context as the tag, and a tag above `MPI_TAG_UB` is an error. That
  limit is 2147483647 with the default PML of Open MPI (ob1) but 8388607 with UCX, the PML that Open MPI chooses on an
  InfiniBand network. The device reads `MPI_TAG_UB` when it starts, so it works with both; with UCX a program can
  create about two million communicators, and the device says so if it reaches the limit.
- **UCX and a locale with a decimal comma.** With a locale such as `es_ES.UTF-8` the UCX of Open MPI 5.0.9 (UCX 1.19.1,
  Rocky Linux 10.3) cannot read its own default settings: it prints `Invalid value for MEM_REG_GROWTH: '0.06ns'` and
  `Failed to read MD config` when the processes start, and it may not be able to use the InfiniBand device. Give the
  processes a locale with a decimal point for the numbers: `export LC_NUMERIC=C` before `mpirun`, and `-x LC_NUMERIC` so
  that `mpirun` passes it to the other nodes. Do not use `LC_ALL=C`: it also changes the character set that Java uses by
  default.

## ibvdev

InfiniBand, iWARP and RoCE, through RDMA verbs. It uses IBVX, a C library over `libibverbs` and
`librdmacm`; build it with `-DFMPJ_DEVICES=ibv` (see [native-build.md](native-build.md)), which needs the
development files of both libraries.

```
fmpjrun -np 16 -npernode 8 -hostfile machines -dev ibvdev -cp app.jar -class my.App
```

Notes:

- The memory that IBVX registers with the adapter is pinned, so it counts against the `memlock` limit of the
  user (`ulimit -l`). On HPC nodes it is normally unlimited; if it is not, raise it, and read
  [Memory of large messages](ibvx.md#memory-of-large-messages).
- It is tuned with environment variables (`IBVX_MEMORY_BUDGET`, `IBVX_RNDV_THRESHOLD`,
  `IBVX_BUFFERS_*`, ...). Pass them to the ranks with `fmpjrun -env NAME=value`.
  [ibvx.md](ibvx.md) lists all of them, how the memory is used and how unexpected messages are handled.
  `IBVX_PRINT_RDMA_DEVICE_INFO=1` prints what each process found and allocated.

## JVM options

Options that `fmpjrun` does not recognize before `-class` or `-jar` go to the JVM of every rank
(`fmpjrun -np 4 -Xmx4g -dev smdev ... -class my.App`). (`fmpjDaemonJvmOpts` in `conf/runtime.properties` is for the daemons and the commands, not for the ranks.)
