# API conformance and coverage

## Statement

**FastMPJ implements MPI-1.3 through the mpiJava 1.2 binding**, except for what this page lists. The two documents it follows are:

- *mpiJava 1.2: API Specification* fixes the names, signatures, classes and constants of the package `mpi`. Where its text and the class listings of its section 8 disagree (`Errorhandler_set` and `Errorhandler_get` are static in section 7.2 and instance methods of `Comm` in section 8.2; `Attr_get` returns `int` in section 5.7 and `Object` in section 8.2), FastMPJ follows section 8. It binds MPI 1.1; where it says nothing about a behaviour, FastMPJ follows the MPI standard.
- *MPI: A Message-Passing Interface Standard, Version 1.3* (May 30, 2008) is the last document of the MPI-1 series. It combines MPI-1.1 with MPI-1.2, which brought corrections and one new function (`MPI_GET_VERSION`), and with later errata, so it is the text that fills the gaps of mpiJava.

`MPI.Get_version()` returns `{1, 2}`, the values of `MPI_VERSION` and `MPI_SUBVERSION` that MPI-1.3 section 7.1.1 gives: version 1.3 adds no function to version 1.2.

Out of scope: the profiling interface of MPI-1.3 chapter 8, and the C and Fortran bindings.

The behaviour of the API was checked against the text of the two documents. The test programs are in the module `fastmpj-it` (`es.udc.gac.fastmpj.it.mpi`, one package for each area of the standard) and run in the devices niodev and smdev with several numbers of processes.

## Verified devices

| Device | State |
|---|---|
| `niodev` (sockets) | The whole test suite passes with JDK 11, 17, 21 and 25. The programs that run with two or more processes also pass on four nodes of a Rocky Linux 10.3 cluster, started through SLURM, with JDK 21: 462 runs pass and one is a declared known failure. |
| `smdev` (shared memory) | The whole test suite passes with JDK 11, 17, 21 and 25. |
| `mpidev` (native MPI) | The suite passes with Open MPI 5.0.7, and with Open MPI 5.0.9 on one node and on two nodes of a Rocky Linux 10.3 cluster, and with Open MPI 5.0.11 on four nodes of another Rocky Linux 10.3 cluster, started through SLURM: 235 runs of the programs with two or more processes pass and five are declared known failures. |
| `ibvdev` (InfiniBand) | The whole test suite passes on two nodes with InfiniBand EDR (100 Gb/s, mlx5 adapter, rdma-core 61, Rocky Linux 10.3, JDK 17; a smoke test also with JDK 11): the programs of `mpi` on one node, the 30 device-layer programs and 62 programs of `mpi` with 4 processes over the two nodes. On four nodes of another cluster (mlx5 adapters, InfiniBand at 100 Gb/s, Rocky Linux 10.3, JDK 21, started through SLURM) the programs with two or more processes also pass: 283 runs pass and one is a declared known failure. Not verified: more than four nodes, iWARP and RoCE hardware, and other InfiniBand software stacks. See [IBVX and the ibvdev device](ibvx.md). |

`psmdev`, `mxmdev`, `mxdev`, `ugnidev` and the Cray ALPS launcher are legacy: they are built, but nobody has run them for this release.

## What is not implemented

- **`Request.Cancel` and `Status.Test_cancelled`** (mpiJava 1.2 section 3.8). `Cancel` throws `MPIErrOther` ("Not Implemented in the current release") and `Test_cancelled` always returns `false`. They are planned for 2.1.0. A consequence: if `Sendrecv` or `Sendrecv_replace` fails while it serializes an object to send, the receive that it had already posted stays posted and may take the next matching message.

## Where FastMPJ differs from the standard or does something that the standard leaves open

1. **Default error handler.** `MPI.ERRORS_RETURN` is the default (MPI-1.3 section 7.2 says `ERRORS_ARE_FATAL`), on purpose, so that a Java program can catch the `MPIException`. `ERRORS_ARE_FATAL` prints the error and aborts the job with exit code 15. Only the errors that a communicator detects go through the handler: those of `Group`, `Datatype`, `Op` and `Request` are always thrown.
2. **After `Finalize`.** `MPI.Initialized()` stays `true` (MPI-1.3 section 7.5), `MPI.Finalized()` is `true`, and both a second `Finalize` and an `Init` throw `MPIErrOther`.
3. **Null or freed communicators.** Any operation on `MPI.COMM_NULL` or on a communicator that has been freed throws `MPIErrComm` (`MPI_ERR_COMM`, MPI-1.3 section 7.3), with these exceptions: `Is_null`, `Get_name`, `Set_name` and `Abort`. `Free` of a null communicator is an error as well, and so is `Free` of `COMM_WORLD` or `COMM_SELF`, and `Compare` with a null or freed communicator. `Create_intercomm` looks at the peer communicator only in the two leaders (MPI-1.3 section 5.6.2).
4. **A process that is left out of a topology** gets a `Cartcomm` or `Graphcomm` object whose `Is_null()` is `true` (mpiJava 1.2 section 5.4: `Is_null` replaces the comparison with `MPI_COMM_NULL`), as `Create` and `Split` do with `MPI.COMM_NULL`. It does not get a Java `null`, which is what MPJ Express returns: a program written for MPJ Express that compares the result with `null` compiles, but the comparison is never true, and it has to call `Is_null()` instead.
5. **`Cartcomm.Sub` with every dimension dropped** returns a communicator of one process with a one-dimensional grid (`dims = {1}`, `coords = {0}`, `periods = {false}`), and `Shift` returns `MPI.PROC_NULL`. Neither mpiJava nor MPI-1.3 define the case; MPI-2.2 (section 7.5.7) gives a grid of zero dimensions.
6. **Results of `Waitsome`, `Testsome`, `Waitany` and `Testany`.** `Waitsome` and `Testsome` return `null` if no request of the array is active (`outcount = MPI_UNDEFINED`) and an array of length zero if some are active and none has completed. `Waitany` and `Testany` return a `Status` whose `index` is `MPI.UNDEFINED` if no request is active.
7. **Reductions with derived datatypes.** The predefined operations (`MPI.SUM`...) accept a derived datatype and combine the elements of its items one by one. It is an extension: MPI-1.3 section 4.9.1 defines them only for the predefined types. `MPI.MAXLOC` and `MPI.MINLOC` are refused with a derived datatype. Operations defined by the user receive whole items, as MPI-1.3 section 4.9.4 says.
8. **`Comm.Pack_size(int, Datatype)`** throws `MPIErrType` if the base type of the datatype is `MPI.OBJECT`, whether it is `MPI.OBJECT` itself or a type derived from it, as mpiJava 1.2 section 3.13 says; use `Pack_size(int, Object[])`.
9. **Sizes that the collectives do not check.** `Gatherv`, `Scatterv`, `Allgatherv`, `Alltoallv` and `Reduce_scatter` do not check that the counts of the processes agree. MPI-1.3 (sections 4.5 to 4.8 and 4.10) says that the type signatures of what one process sends and another receives must be equal, and it does not ask the implementation to detect a program that breaks the rule; FastMPJ does not, and what happens then is not defined.
10. **`Comm.Attr_get` returns an `Object`**, as the listing of mpiJava 1.2 section 8.2 declares it (the text of section 5.7 says `int`). Its keys are the `int` constants `MPI.TAG_UB`, `MPI.HOST`, `MPI.IO` and `MPI.WTIME_IS_GLOBAL`, the four that section 5.7 names (the listing of section 8.1 declares the first three); the values are `Integer`, and `Boolean` for `WTIME_IS_GLOBAL`. Any other key throws `MPIErrArg`.
11. **`Datatype.finalize()`, `Group.finalize()` and `Op.finalize()`** are the public bindings of `MPI_TYPE_FREE`, `MPI_GROUP_FREE` and `MPI_OP_FREE`, as in mpiJava 1.2 (section 2.4, explicit calls to destructors "are absorbed into finalize methods"). The garbage collector calls them, and a program may call them to release the object at once (the object lets go of its internal state, and it must not be used afterwards). `Comm` has an explicit `Free()` instead because freeing a communicator is collective. Java deprecates `Object.finalize()`, but the methods are part of the API of mpiJava and MPJ Express, so they stay.

## Extensions

These are members that mpiJava 1.2 does not define. They never change what the mpiJava members do.

- **The MPI-1.2 function that mpiJava leaves out:** `MPI.Get_version`.
- **MPI-2 functions:** `MPI.Init_thread`, `Is_thread_main`, `queryThread` and the `THREAD_*` constants, `MPI.Finalized`, `Comm.Set_name`/`Get_name`, `Datatype.Set_name`/`Get_name`, the caching of attributes (the class `Keyval`, `MPI.Comm_create_keyval`, `Comm_free_keyval`, `Comm.Get_attr`/`Set_attr`/`Delete_attr`), `Request.Get_status`.
- **`MPI.UNIVERSE_SIZE`** (MPI-2), a `Keyval` read with `Get_attr`.
- **Null handles as constants:** `MPI.COMM_NULL`, `MPI.GROUP_NULL`. (`MPI.REQUEST_NULL` is in mpiJava 1.2, section 3.7.)
- **`MPI.Buffer_attach(BufferMPI)`**, with the space counted in elements of a datatype. The standard form of mpiJava is `Buffer_attach(byte[])`, with the space in bytes, and it is also implemented.
- **`Comm.Pack_size(int, Object[])`**, the size of the packed form of objects.
- **`Status.numObj`**, the number of objects received with `MPI.OBJECT`.
- **Other constants of `MPI`:** `EMPTY_STATUS`, an empty status (the completion operations return a new one each time, not this object); and `NUM_OF_PROCESSORS`, the number of processors that the Java virtual machine can use (MPJ Express 0.44 has both).

## Moving from MPJ Express

A program written for MPJ Express 0.44 compiles with FastMPJ unless it uses one of the members below. The list was made by comparing the public members of the 18 classes that the javadoc of MPJ Express documents (`Cartcomm`, `CartParms`, `Comm`, `Datatype`, `Errhandler`, `Graphcomm`, `GraphParms`, `Group`, `Intercomm`, `Intracomm`, `MPI`, `MPIException`, `Op`, `Prequest`, `Request`, `ShiftParms`, `Status` and `User_function`, all of which exist in FastMPJ) with those of FastMPJ, and checking each difference in its source code and its javadoc.

| MPJ Express 0.44 | FastMPJ |
|---|---|
| `ShiftParms.rank_source`, `ShiftParms.rank_dest` | `rankSource`, `rankDest` (the names of mpiJava 1.2) |
| `MPI.Buffer_attach(ByteBuffer)` | `MPI.Buffer_attach(byte[])` |
| `MPI.Errorhandler_set(Errhandler)`, `MPI.Errorhandler_get()` (static) | `comm.Errorhandler_set(Errhandler)`, `comm.Errorhandler_get()` (methods of `Comm`, as mpiJava 1.2 says) |
| `MPI.initThread(int, int, String[])`, `MPI.isMainThread()` | `MPI.Init_thread(String[], int)`, `MPI.Is_thread_main()` (other names and parameters) |
| `Comm.Attr_delete(int)` | does not exist |
| `Group.free()`, `Datatype.free()`, `Op.free()`, `Status.free()` | do not exist |
| `Datatype.getType()`, `Datatype.getByteSize()`, `Datatype.baseType`, `Group.code`, `Op.opCode` | do not exist (they are public members of the implementation of MPJ Express) |
| `Group.EMPTY`, `Comm.group` | exist but are not public |
| `MPI.SEND_OVERHEAD`, `MPI.RECV_OVERHEAD`, `MPI.NULL`, `MPI.DEBUG`, `MPI.isOldSelected` | do not exist (`MPI.BSEND_OVERHEAD` does) |
| `new Status()`, `new GraphParms()` | the constructors are not public |
| `Comm.mpjdevComm`, `Group.mpjdevGroup`, `Request.req`, the constructors of `Status`, `Group` and `Request` that take a type of `mpjdev`, `Comm.Pack` and `Comm.Unpack` with an `mpjbuf.Buffer`, and `MPJDevException`, the superclass of `MPIException` | do not exist: they use the internal packages `mpjdev` and `mpjbuf` of MPJ Express (`MPIException` extends `RuntimeException`) |

The classes of the package `mpi` that MPJ Express makes public but does not document (the class of each predefined operation, such as `SumInt`, the packers, `IntracommImpl`, `Vector`, `Struct`, `Indexed`...) are its implementation: in FastMPJ they are not public or do not exist.

One difference does not stop a program from compiling and is described in the list above: a process that is left out of a topology gets an object and not `null` (item 4), so a comparison with `null` compiles and is never true.

## Moving from FastMPJ 1.x

FastMPJ 1.0_7 did not follow the mpiJava specification in some places, and 2.0.0 does. [Migrating from FastMPJ 1.0_7](migration-from-1.0_7.md#programs) lists what no longer compiles and what compiles but behaves differently; the [CHANGELOG](../CHANGELOG.md) has every change.
