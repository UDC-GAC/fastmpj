# IBVX

IBVX (InfiniBand Verbs eXpress) is a scalable and efficient low-level C message-passing
library for communication on InfiniBand, iWARP and RoCE networks. FastMPJ uses it through
the `ibvdev` device.

## Building

IBVX needs the development files of `libibverbs` and `librdmacm` (packages `libibverbs-dev`
and `librdmacm-dev` on Debian and Ubuntu) and CMake 3.16 or later. It is normally built together
with the rest of the native code of FastMPJ (see `docs/native-build.md`), but it can also be
built on its own:

```
cmake -S native/ibvx -B build-ibvx -DCMAKE_INSTALL_PREFIX=/path/to/prefix
cmake --build build-ibvx
cmake --install build-ibvx
```

This installs `lib/libibvx.so`, `include/ibvx.h`, `etc/ibvx.conf` and the test programs and
the `runIBVX.sh` script in `bin/`.

## Configuration

Set the `IBVX_HOME` environment variable to the installation prefix: IBVX reads its settings
from `$IBVX_HOME/etc/ibvx.conf`, which describes every option. When IBVX is used from FastMPJ,
`IBVX_HOME` defaults to `FMPJ_HOME`. The options can also be set as environment variables
with the same names, which takes precedence over the configuration file.

How IBVX uses memory, what it does with the messages that nobody has asked for yet and the
settings that control both are described in `docs/ibvx.md`.

## Testing

`bin/runIBVX.sh` launches an IBVX program on the machines listed in a file, one host name or
IP address per line, using ssh:

```
$ cat machines
host1
host2
$ $IBVX_HOME/bin/runIBVX.sh machines $IBVX_HOME/bin/ibvx_hello_world
host1: Hello World from 0 of 2
host2: Hello World from 1 of 2
```

`bin/ibvx_pingpong` measures the latency and the bandwidth of a ping-pong between two hosts
for several message sizes, and is launched in the same way. `bin/ibvx_eagerbench` measures small
messages (latency, synchronous sends, a receive of a message that has already arrived, a receive
from any source). The tests of the library are in `test/` and run with `ctest` in the build
directory (those that need an RDMA device are skipped without one; soft-RoCE is enough).

## Authors

* Roberto R. Expósito
* Guillermo L. Taboada

## License

IBVX is part of FastMPJ and is distributed under the GNU General Public License, version 3 or
later (see the `LICENSE` file at the root of the repository).
