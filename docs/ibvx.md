# IBVX and the `ibvdev` device

`ibvdev` is the InfiniBand, iWARP and RoCE device of FastMPJ. It uses IBVX, a C library over the verbs API (`libibverbs`, `librdmacm`). This page describes how IBVX uses memory, what happens with the messages that nobody has asked for yet, and the settings that control both. The settings are in `$IBVX_HOME/etc/ibvx.conf` (which explains each one), and each can also be given as an environment variable of the same name, which wins over the file. `IBVX_HOME` is `FMPJ_HOME` unless it is set.

## How a message travels

IBVX has two protocols, chosen by the size of the message (`IBVX_RNDV_THRESHOLD`, 32 KiB by default, from 24 bytes to 256 KiB: the messages of the rendezvous protocol travel in buffers of the size of the threshold plus a header of 8 bytes, and the largest of them has 24 bytes of data; the memory that the pools of buffers register grows with the threshold. A value outside that range is changed to the nearest limit and IBVX says so on its standard error):

- **Eager**, up to the threshold. The data are copied into a registered buffer of the sender and sent with `SEND`; they arrive in a registered buffer of the receiver, which gives them to the receive that matches (one copy more, to the array of Java).
- **Rendezvous**, above it. The sender announces the message with a small one, the receiver answers with the address of memory that it has registered for the receive, and the sender writes the data into it with `RDMA WRITE`. There is no copy at the receiver apart from the one to the array of Java.

A synchronous send (`issend`, `ssend`) of a small message also goes eager: the receiver acknowledges it when a receive matches it, and that is what completes the send.

## Memory

All the memory that IBVX registers with the device is pinned, so it counts against the `memlock` limit of the user (`ulimit -l`): raise it (it is usually unlimited on the nodes of an HPC system) or `ibvdev` fails when it starts to register buffers.

Every process has:

- **A send pool**, `IBVX_BUFFERS_SEND` buffers (64 by default), each as large as the eager threshold plus a header.
- **A receive pool for each of the other processes**. The number of buffers is not fixed: it is what is left of the **memory budget** after the send pool, divided among the other processes and rounded down, between `IBVX_BUFFERS_RECV_MIN` (8) and `IBVX_BUFFERS_RECV_MAX` (128). The budget is `IBVX_MEMORY_BUDGET`, 256 MiB for each process by default. A job of two processes gets 128 buffers for its only peer; one of 100 processes gets about 80 for each; one of a thousand gets the minimum and a warning that the budget is not enough. `IBVX_BUFFERS_RECV` set to a number from 8 to 1024 skips the computation. A receive pool cannot be larger than the receive queue of a connection, `IBVX_MAX_RECV_WR` (128), so raise that setting too to use more.
- **A pool of control messages**, `IBVX_BUFFERS_CONTROL` buffers of 64 bytes (512 by default, 0 for none), for the answers of the rendezvous protocol, the acknowledgements and any other message of up to 56 bytes of data that the device cannot send *inline*. It exists only if the inline size of the device (`IBVX_INLINE_DATA`) is smaller than 64 bytes. It keeps the messages of the protocol from waiting for the buffers that data are using.
- **A pool of copies** for the non-blocking operations of Java, which grows when it needs and gives memory back when it has too much idle.

Each pool is a single block of memory registered once.

### Memory of large messages

A blocking send or receive of a message above the rendezvous threshold registers the Java array that holds it. IBVX keeps that registration in a cache (`IBVX_RCACHE=1`, the default), so the next operation on the same array finds it already registered. What was registered before a garbage collection is not used after it, because the virtual machine may have given that memory back to the system; it is released with the next large message. **Apart from that the cache has no limit**: a program that sends or receives large messages through many different arrays between two collections pins all of them, and it can run out of `memlock` (or of memory that may be pinned). The process then ends with `ibv_reg_mr: ... No se pudo asignar memoria` (the message of your system's language) and the job is aborted. The non-blocking operations are not affected: they use the pool of copies, which reuses its memory.

With ZGC and Shenandoah, which move the objects and free their memory while the program runs, `ibvdev` does not use the cache: each blocking large message registers its memory and releases it, as with `IBVX_RCACHE=0`, and that makes these messages slower. The default collectors of Java (G1, and the serial one in small machines) and the parallel one use it.

This only matters if `memlock` is not unlimited, which is rare on the nodes of an HPC system. If your program reaches it, set `IBVX_RCACHE=0`: every operation then registers its memory and releases it when it ends, so nothing accumulates, at the price of registering for each large message. Checked over soft-RoCE with 2 processes that exchange 100 blocking messages of 1 MiB, each in a different array, with `ulimit -l` at 64 MiB: it aborts with the cache and ends correctly with `IBVX_RCACHE=0`. The cost of `IBVX_RCACHE=0` has not been measured on InfiniBand hardware. A cache with a limit and eviction is planned for a later release.

With `IBVX_PRINT_RDMA_DEVICE_INFO=1` every process prints the device, the inline size, the pools and the registered memory at start.

## Start

`MPI.Init` connects every process with all the others, and for that they have to exchange some data first. `IBVX_INIT` chooses how:

- **`TCP`** (the default) uses the ordinary network: the first process listens on one port, all the others connect to it, and it gives each one the data of the rest. `TCP_V3` is an old name of this method. The older methods `TCP_V1` and `TCP_V2` were removed, and their names now mean `TCP`, with a warning.
- **`RDMA_CM`** uses the connection manager of the RDMA network. The names in the machines file have to resolve to the IP addresses of the RDMA interfaces (IPoIB on InfiniBand). iWARP devices need it.

A process that finds nobody listening on the port of the first one tries again, for `IBVX_CONNECT_TIMEOUT` seconds at most (300 by default). If a process ends in the middle of the exchange, `MPI.Init` fails. With `RDMA_CM`, `IBVX_CONNECT_TIMEOUT` is the time that a process has to connect with all the others: then `MPI.Init` fails and says which ones are missing.

## Messages that nobody has asked for

A process may receive messages before its program has posted the receive that wants them, or while it waits for a different message. The receive buffers of a source would fill up, and the sender would have to stop until there was room. IBVX does not let that happen: when the buffers that are waiting for a message fall below a quarter of the pool of a source, it copies the messages that nobody has taken out of the pool, into memory of its own, and puts the buffers back, until half of them are free again. The messages keep their order, and are found in the same way whether they are in the pool or in a copy.

What this means for a program:

- A sender is not stopped by a receiver that is not receiving, and a receiver can take its messages in any order. In earlier versions a process that received more messages from another than its pool could hold, without having asked for them, hung without any error message.
- The copies live in the memory of the process, so a program that sends millions of small messages that nobody receives will use memory in the receiver, as with any MPI library. The data of a message above the eager threshold stay in the sender until the receiver asks for them, so only the small announcements of those are queued.
- A receiver that takes its messages as they come does not pay for the copy.
- Send operations still have limits: a process whose send pool is full (64 buffers of messages that are waiting to be delivered) waits for one to be free.

## Receive from any source

A receive or a probe from any source gets the message that arrived first among all the sources, and those of one source come in the order in which it sent them.

## Tests and benchmarks

The tests are in `native/ibvx/test` and run with `ctest` in the build directory; those that need an RDMA device are skipped without one, and they all work over soft-RoCE (`rdma_rxe`). The device-layer programs of `fastmpj-it` run on `ibvdev` with `-dev ibvdev`. `bin/ibvx_eagerbench` and the class `es.udc.gac.fastmpj.it.bench.DeviceEagerBench` measure small messages; `bin/ibvx_pingpong` measures latency and bandwidth by size. Soft-RoCE is functional only: it says nothing about performance, which has to be measured on the real network. On two nodes with InfiniBand EDR (100 Gb/s), `bin/ibvx_eagerbench` measured 1.3 us one way for 8 bytes and `DeviceEagerBench` 2.6 us; a ping-pong of `mpi` (`PingPong` of the micro-benchmarks of 1.0_7, median of 3 runs) gave 1.2 us for 1 byte, against 1.5 us of the 1.0_7, and about 10.8 GiB/s for 4 MiB, the same as the 1.0_7.
