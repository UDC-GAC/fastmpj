# Third-party software

FastMPJ is licensed under the GNU General Public License v3.0 or later (see
[LICENSE](LICENSE)). This file lists the external software that FastMPJ depends
on or can be built against.

**This repository contains no third-party binaries.** The release archives also
include `lib/jhwloc.jar` (jhwloc, LGPL-3.0-or-later; its license is inside the
jar) and the JavaScript libraries that `javadoc` adds to the API documentation
(licenses in `docs/javadoc/legal/`). Everything else listed below is installed
separately by the user, and each package remains under its own license. The
licenses are summarized for convenience and may change between versions: check
the license of the version you install.

## Required to build and run

| Component | Used by | License |
|---|---|---|
| A Java runtime and compiler (JDK 11 or later) | everything | depends on the JDK distribution (e.g. GPL-2.0 with Classpath Exception for OpenJDK) |
| [jhwloc](https://github.com/UDC-GAC/jhwloc) (`es.udc.gac:jhwloc`) | processor binding (`-cpu-bind`, `-display-binding`) | LGPL-3.0-or-later |
| [hwloc](https://www.open-mpi.org/projects/hwloc/) 2.0 or later | native part of jhwloc | BSD-3-Clause |

## Native devices (optional, built from source by the user)

FastMPJ ships only the sources of its JNI code. You build the devices you need
against the libraries installed on your system. Nothing is linked, and no
binary is produced, until you do so.

| Device / feature | Depends on | License of the dependency |
|---|---|---|
| `ibvdev` | IBVX (part of this project, GPL-3.0-or-later), `libibverbs` and `librdmacm` from [rdma-core](https://github.com/linux-rdma/rdma-core) | GPL-2.0 or BSD-2-Clause (dual license) |
| `mpidev` | a native MPI library, e.g. [Open MPI](https://www.open-mpi.org/) or [MPICH](https://www.mpich.org/) | BSD-3-Clause (Open MPI), MPICH license (BSD-like) |
| PBS/Torque launcher (`TMLauncher`) | the TM library of TORQUE (`tm.h`) | OpenPBS v2.3 license, which the FSF considers incompatible with the GPL |

### Legacy devices (no longer supported or tested)

| Device / feature | Depends on | License of the dependency |
|---|---|---|
| `psmdev` | PSM / PSM2 (`psm.h`, `psm_mq.h`) | dual BSD / GPL-2.0 (Intel) |
| `mxmdev` | Mellanox MXM (`mxm/api/*.h`) | vendor license, check your MXM version |
| `mxdev` | Myrinet Express or Open-MX (`myriexpress.h`) | proprietary (MX) or open source (Open-MX), check your version |
| `ugnidev` | Cray uGNI (`gni_pub.h`) | proprietary (Cray) |
| ALPS launcher (`alps-spawner`) | Cray PMI (`pmi.h`) | proprietary (Cray) |

## Licensing notes

- The GPL-3.0 does not treat proprietary or GPL-incompatible libraries as
  system libraries. If you build FastMPJ against one of the libraries marked
  proprietary or incompatible above, you may use the result yourself, but
  **whoever redistributes the resulting binaries is responsible for complying
  with the licenses of all the components involved**. FastMPJ does not grant any
  additional linking permission.
- The API of the `mpi` package follows the mpiJava 1.2 / MPJ specification.
  The specification is an interface, not code, and no mpiJava source code is
  included in this repository.
