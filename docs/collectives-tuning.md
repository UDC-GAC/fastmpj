# Tuning the collective operations

Every collective operation (`Bcast`, `Gather`, `Allreduce`, ...) has several algorithms. FastMPJ picks one
for each call from a small table that you can change, without recompiling anything, in
`conf/collectives.properties`. The best algorithm depends on your network, your device and your message
sizes, so the defaults are a reasonable start and not an optimum for every system.

Nothing here changes the result of an operation, only how it is computed. (The test suite forces every
algorithm of every operation and checks the results.)

## How the choice is made

For each operation there is a table of four cells, chosen by the number of processes of the communicator and
by the size of the message:

|  | fewer than `Proc` processes | `Proc` processes or more |
|---|---|---|
| message size **below** `Size` | cell `11` | cell `12` |
| message size **at or above** `Size` | cell `21` | cell `22` |

The keys are the name of the operation followed by `Size`, `Proc`, `11`, `12`, `21` and `22`. For example
`bcastSize=8192`, `bcastProc=16`, `bcast11=3`. The value of a cell is the number of an algorithm of that
operation (see [the algorithms](#the-algorithms)).

- **The message size is the `count` of the call, in elements of the datatype, not in bytes.** With
  `bcastSize=100`, a broadcast of 99 `int`s uses cell `11` or `12` and one of 100 `int`s uses cell `21`
  or `22`. Each operation uses the count that it has per process: `count` for `Bcast`, `Reduce`, `Allreduce`
  and `Scan`; `sendcount` for `Gather`, `Allgather` and `Alltoall`; `recvcount` for `Scatter`. For the
  operations with a count for each process (`Gatherv`, `Scatterv`, `Allgatherv`, `Reduce_scatter`) the
  selection uses a value derived from those counts; the log shows it (see below).
- **The number of processes is the size of the communicator** that runs the operation, not of the job.
- **`Barrier` and `Alltoallv` have only the cells `11` and `12`**, chosen by the number of processes: there
  is no message size for them (`barrierSize`, `barrier21`, `alltoallv22`... are not keys, see below).

## The defaults

These are the values in the jar, which are also in the file that comes with the distribution:

| Operation | Key prefix | `Size` | `Proc` | `11` | `12` | `21` | `22` |
|---|---|---|---|---|---|---|---|
| `Bcast` | `bcast` | 8192 | 16 | 3 | 1 | 1 | 1 |
| `Gather` | `gather` | 1024 | 64 | 12 | 11 | 12 | 12 |
| `Scatter` | `scatter` | 1024 | 8 | 20 | 21 | 20 | 20 |
| `Gatherv` | `gatherv` | 1024 | 64 | 32 | 31 | 32 | 32 |
| `Scatterv` | `scatterv` | 1024 | 8 | 40 | 41 | 40 | 40 |
| `Allgather` | `allgather` | 8192 | 8 | 55 | 55 | 54 | 54 |
| `Allgatherv` | `allgatherv` | 8192 | 8 | 61 | 61 | 64 | 64 |
| `Alltoall` | `alltoall` | 4096 | 64 | 73 | 70 | 70 | 70 |
| `Alltoallv` | `alltoallv` | - | 32 | 81 | 80 | - | - |
| `Reduce` | `reduce` | 4096 | 64 | 92 | 91 | 91 | 91 |
| `Allreduce` | `allreduce` | 4096 | 32 | 104 | 104 | 104 | 103 |
| `Reduce_scatter` | `reducescatter` | 128 | 64 | 112 | 110 | 112 | 112 |
| `Scan` | `scan` | 8192 | 8 | 120 | 120 | 120 | 120 |
| `Barrier` | `barrier` | - | 32 | 132 | 133 | - | - |

## Changing them

Edit `conf/collectives.properties` of your installation, or create it. **You only need to write the keys that
you want to change**: the others keep the values of the jar. Without the file, the jar values are used. The
file is read when each process starts, so a change applies to the next job, and every process of a job has to
read the same values (on a cluster, install the file on every node, or keep `FMPJ_HOME` on a shared
directory).

```
# Broadcast: use the MST algorithm (1) for every message, whatever the number of processes
bcast11=1
bcast12=1
bcast21=1
bcast22=1

# Allreduce: the limit between small and large messages is 16384 elements
allreduceSize=16384
```

**The file is checked when `MPI.Init` runs**, before the device is started, so a mistake stops the job at
once and no process runs. It is an error if:

- a key is not one of the keys of an operation (a typo such as `bcast1l`, a different case, or a key that the
  operation does not have, like `barrierSize`);
- a value is not an integer (spaces around it are ignored);
- `Size` or `Proc` is not a positive integer;
- the value of a cell is not the number of an algorithm of that operation (`bcast11=11` is wrong: 11 is a
  `Gather` algorithm).

The message names every mistake, with its key and value and the file, and says which keys or algorithms are
valid:

```
Error in MPI.Init() method: collectives.properties is not valid (/opt/fmpj/conf/collectives.properties):
bcast11=999 is not an algorithm of Bcast (they are 1, 2, 3, 4, 5); bcast1l is not a key of Bcast (they are
bcastSize, bcastProc, bcast11, bcast12, bcast21, bcast22)
```

What is checked is the file, not the circumstances of a call. Some algorithms have a condition and fall back
to another one if it is not met, without an error, because it depends on the number of processes of each
call: the `BTe` ones (`Barrier`, `Allgather`, `Allgatherv`, `Allreduce`) need a number of processes that is a
power of two. For example `Barrier` with algorithm 130 on 3 processes runs the duplex algorithm (131), and `Allgather`
with 55 on 3 processes runs the non-blocking FT one (50). `Allreduce` with 104 runs the duplex one (103) on 8
processes or more, and the non-blocking FT one (100) on fewer.

## Which algorithm ran

Set `fmpjLogLevel=debug` in `conf/runtime.properties`. Every process then writes a file in the log directory
(`$FMPJ_HOME/logs`, see [launchers.md](launchers.md#settings-of-the-daemons)), and in it, once for each
operation, algorithm and size of the communicator, a line like:

```
Collective algorithm selected: operation=Bcast, algorithm=Blocking FT Bcast, commRank=0, commSize=4, count=10
```

At `trace` level there is a line for every call (`Collective call: ...`), which is a lot. Leave the log `off`
(the default) when you measure time.

## Tuning

1. Write a benchmark that is like your application: the operation, the number of processes and the message
   sizes that you use. Run it with `-dev` the device you will use, on the nodes and network you will use.
2. For one operation, force each algorithm in turn (set the four cells to the same number), run the
   benchmark, and check in the log that it was that algorithm.
3. Then set the cells: the algorithm that was best for small messages in the `1x` cells and for large ones in
   the `2x` cells, and `Size` at the message size where the best one changes. Do the same for the `Proc`
   limit if the best algorithm changes with the number of processes.
4. Repeat the benchmark with the new file, on the number of processes of your real jobs.

Tune one operation at a time, and measure again after any change of device, network or number of nodes.

## The algorithms

The descriptions are the ones in `collectives.properties`, and the names are those of the log. NB and B
stand for non-blocking and blocking; the rest of the short names (FT, MST, BDE, BKT, BT) are the ones that
the code uses for the families of algorithms.

### Bcast (`bcast`)

| Number | Algorithm |
|---|---|
| 1 | MST-algorithm for Broadcast |
| 2 | Non-Blocking FT algorithm for Broadcast |
| 3 | Blocking FT algorithm for Broadcast |
| 4 | Duplex algorithm for broadcast |
| 5 | FaT algorithm for broadcast |

### Gather (`gather`)

| Number | Algorithm |
|---|---|
| 10 | Non-Blocking FT algorithm for Gather |
| 11 | MST-algorithm for Gather |
| 12 | Non-Blocking FT algorithm 1 for Gather |
| 13 | Blocking FT algorithm for Gather |

### Scatter (`scatter`)

| Number | Algorithm |
|---|---|
| 20 | Non-Blocking FT algorithm for Scatter |
| 21 | MST-algorithm for Scatter |

### Gatherv (`gatherv`)

| Number | Algorithm |
|---|---|
| 30 | Non-Blocking FT algorithm for Gatherv |
| 31 | MST-algorithm for Gatherv |
| 32 | Non-Blocking FT algorithm version 1 for Gatherv |
| 33 | Blocking FT algorithm for Gatherv |

### Scatterv (`scatterv`)

| Number | Algorithm |
|---|---|
| 40 | Non-Blocking FT algorithm for Scatterv |
| 41 | MST-algorithm for Scatterv |

### Allgather (`allgather`)

| Number | Algorithm |
|---|---|
| 50 | Non-Blocking FT algorithm for Allgather |
| 51 | Non-Blocking BDE-algorithm for Allgather |
| 52 | Blocking BKT-algorithm for Allgather |
| 53 | Duplex algorithm for Allgather |
| 54 | Non-Blocking BKT-algorithm for Allgather |
| 55 | BT (Exotic) algorithm for Allgather |

### Allgatherv (`allgatherv`)

| Number | Algorithm |
|---|---|
| 60 | Non-Blocking FT algorithm for Allgatherv |
| 61 | Non-Blocking BDE-algorithm for Allgatherv |
| 62 | Blocking BKT-algorithm for Allgatherv |
| 63 | Duplex algorithm for Allgatherv |
| 64 | Non-Blocking BKT-algorithm for Allgatherv |
| 65 | BT (Exotic) algorithm for Allgatherv |

### Alltoall (`alltoall`)

| Number | Algorithm |
|---|---|
| 70 | Non-Blocking FT algorithm for Alltoall |
| 71 | Non-Blocking FT algorithm version 1 for Alltoall |
| 72 | Non-Blocking FT algorithm version 2 for Alltoall |
| 73 | Blocking FT algorithm for Alltoall |

Algorithm 73, the default for small messages, does not run the same schedule on every device. A process posts all its
receives, sends to the others (blocking sends, one after another) and then waits for the receives: a send that has to
wait for its receive (the rendezvous protocol) always finds it posted, so it cannot deadlock for any message size. Where the
device says that a send of that many bytes completes without the receive (`Device.sendCompletesBeforeReceive`: smdev up to
`-psl` bytes, where the send is a copy in memory, and ibvdev up to its rendezvous threshold, where IBVX copies the message
to a registered buffer and posts it) and the buffer holds primitives, it runs the schedule of FastMPJ 1.0_7
instead: every send to the others, starting at the next process, and then every receive, which was up to 1.9 times faster with 4 processes
and messages from 1 B to 1 KiB (measured on one machine). The size that counts is that of one message in bytes (`sendcount` times the size of the
datatype), not the `sendcount` of the table. Arrays of objects always keep the first schedule.

### Alltoallv (`alltoallv`)

| Number | Algorithm |
|---|---|
| 80 | Non-Blocking FT algorithm for Alltoallv |
| 81 | Non-Blocking FT algorithm version 1 for Alltoallv |
| 82 | Non-Blocking FT algorithm version 2 for Alltoallv |
| 83 | Blocking FT algorithm for Alltoallv |

### Reduce (`reduce`)

| Number | Algorithm |
|---|---|
| 90 | Non-Blocking FT algorithm for Reduce |
| 91 | MST-algorithm for Reduce |
| 92 | Blocking FT algorithm for Reduce |

### Allreduce (`allreduce`)

| Number | Algorithm |
|---|---|
| 100 | Non-Blocking FT algorithm for Allreduce |
| 101 | Blocking BDE-algorithm for Allreduce |
| 102 | Non-Blocking BDE-algorithm for Allreduce |
| 103 | Duplex algorithm for Allreduce |
| 104 | BT (Exotic) algorithm for Allreduce |

### Reduce_scatter (`reducescatter`)

| Number | Algorithm |
|---|---|
| 110 | Duplex algorithm for Reduce-Scatter |
| 111 | Bcloking BDE-algorithm for Reduce-Scatter |
| 112 | Non-Blocking BDE-algorithm for Reduce-Scatter |
| 113 | Blocking BKT-algorithm for Reduce-Scatter |
| 114 | Non-Blocking BKT-algorithm for Reduce-Scatter |

### Scan (`scan`)

| Number | Algorithm |
|---|---|
| 120 | Non-Blocking FT algorithm for Scan |
| 121 | OneToOne algorithm for Scan |

### Barrier (`barrier`)

| Number | Algorithm |
|---|---|
| 130 | BT (Exotic) algorithm for Barrier |
| 131 | Duplex algorithm for Barrier (Gather+Bcast) |
| 132 | BT algorithm for Barrier |
| 133 | Duplex Barrier Optimized (nb1FGather+bFTBcast | MSTGather+MSTBcast) |

