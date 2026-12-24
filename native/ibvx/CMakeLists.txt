# IBVX: low-level message-passing library for InfiniBand, iWARP and RoCE.
# It can be built on its own or as part of ../CMakeLists.txt.
cmake_minimum_required(VERSION 3.16)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
	project(ibvx VERSION 1.8 LANGUAGES C)
	# Install in lib, not in lib64 or the multiarch directories
	set(CMAKE_INSTALL_LIBDIR lib)
	include(GNUInstallDirs)
	enable_testing()
endif()

find_path(IBVERBS_INCLUDE_DIR infiniband/verbs.h)
find_library(IBVERBS_LIBRARY ibverbs)
find_path(RDMACM_INCLUDE_DIR rdma/rdma_cma.h)
find_library(RDMACM_LIBRARY rdmacm)

if(NOT (IBVERBS_INCLUDE_DIR AND IBVERBS_LIBRARY AND RDMACM_INCLUDE_DIR AND RDMACM_LIBRARY))
	message(FATAL_ERROR "IBVX needs libibverbs and librdmacm (e.g. libibverbs-dev and librdmacm-dev)")
endif()

add_library(ibvx SHARED
	src/IBVBufferCache.c
	src/IBVBufferPool.c
	src/IBVRequestList.c
	src/ibv.c
	src/ibvx.c
	src/rdma_cm.c
	src/tcp_exchange.c
	src/utils.c)
# include/ only has the public API (ibvx.h); the other headers are private and live in src/
target_include_directories(ibvx
	PUBLIC include ${IBVERBS_INCLUDE_DIR}
	PRIVATE src ${RDMACM_INCLUDE_DIR})
# The tests of two processes call libibverbs themselves (has_rdma_device), so it is public
target_link_libraries(ibvx PUBLIC ${IBVERBS_LIBRARY})
target_link_libraries(ibvx PRIVATE ${RDMACM_LIBRARY})
target_compile_options(ibvx PRIVATE -O3 -Wall)
# Same ABI version as the autotools build of IBVX 1.8 (libtool -version-info 1:0:0)
set_target_properties(ibvx PROPERTIES VERSION 1.0.0 SOVERSION 1)
# Let the installed programs find libibvx in the same prefix
set(CMAKE_INSTALL_RPATH "\$ORIGIN;\$ORIGIN/../lib")

add_executable(ibvx_hello_world test/ibvx_hello_world.c)
add_executable(ibvx_pingpong test/ibvx_pingpong.c)
add_executable(ibvx_eagerbench test/ibvx_eagerbench.c)
target_link_libraries(ibvx_eagerbench PRIVATE ibvx)
target_link_libraries(ibvx_hello_world PRIVATE ibvx)
target_link_libraries(ibvx_pingpong PRIVATE ibvx)

# Tests that need no RDMA device (ctest)
add_executable(ibvx_cache_test test/ibvx_cache_test.c)
target_include_directories(ibvx_cache_test PRIVATE src)
target_link_libraries(ibvx_cache_test PRIVATE ibvx)
add_test(NAME ibvx_cache_test COMMAND ibvx_cache_test)
set_tests_properties(ibvx_cache_test PROPERTIES TIMEOUT 30)

add_executable(ibvx_socket_test test/ibvx_socket_test.c)
target_link_libraries(ibvx_socket_test PRIVATE ibvx)
add_test(NAME ibvx_socket_test COMMAND ibvx_socket_test)
set_tests_properties(ibvx_socket_test PROPERTIES TIMEOUT 90)

add_executable(ibvx_config_test test/ibvx_config_test.c)
target_link_libraries(ibvx_config_test PRIVATE ibvx)
add_test(NAME ibvx_config_test COMMAND ibvx_config_test)
set_tests_properties(ibvx_config_test PROPERTIES TIMEOUT 30)

add_executable(ibvx_exchange_test test/ibvx_exchange_test.c)
target_include_directories(ibvx_exchange_test PRIVATE src ${RDMACM_INCLUDE_DIR})
target_link_libraries(ibvx_exchange_test PRIVATE ibvx)
add_test(NAME ibvx_exchange_test COMMAND ibvx_exchange_test)
set_tests_properties(ibvx_exchange_test PROPERTIES TIMEOUT 120)

add_executable(ibvx_listen_test test/ibvx_listen_test.c)
target_link_libraries(ibvx_listen_test PRIVATE ibvx)
add_test(NAME ibvx_listen_test COMMAND ibvx_listen_test)
set_tests_properties(ibvx_listen_test PROPERTIES TIMEOUT 30 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

add_executable(ibvx_rdma_cm_timeout_test test/ibvx_rdma_cm_timeout_test.c)
target_include_directories(ibvx_rdma_cm_timeout_test PRIVATE src ${RDMACM_INCLUDE_DIR})
target_link_libraries(ibvx_rdma_cm_timeout_test PRIVATE ibvx)
add_test(NAME ibvx_rdma_cm_timeout_test COMMAND ibvx_rdma_cm_timeout_test)
set_tests_properties(ibvx_rdma_cm_timeout_test PROPERTIES TIMEOUT 30 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

# Tests with two processes that need an RDMA device (soft-RoCE is enough); they are skipped (code 77) if there is none
add_executable(ibvx_sync_test test/ibvx_sync_test.c)
target_link_libraries(ibvx_sync_test PRIVATE ibvx)
add_test(NAME ibvx_sync_test COMMAND ibvx_sync_test)
# IBVX_HOME is where the library looks for etc/ibvx.conf
set_tests_properties(ibvx_sync_test PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

add_executable(ibvx_sink_test test/ibvx_sink_test.c)
target_link_libraries(ibvx_sink_test PRIVATE ibvx)
add_test(NAME ibvx_sink_test COMMAND ibvx_sink_test)
set_tests_properties(ibvx_sink_test PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

# The same without the cache of registered memory, which changes how the memory of a rendezvous is registered and released
add_test(NAME ibvx_sink_test_norcache COMMAND ibvx_sink_test)
set_tests_properties(ibvx_sink_test_norcache PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR};IBVX_RCACHE=0")

add_executable(ibvx_moved_test test/ibvx_moved_test.c)
target_include_directories(ibvx_moved_test PRIVATE src)
target_link_libraries(ibvx_moved_test PRIVATE ibvx)
add_test(NAME ibvx_moved_test COMMAND ibvx_moved_test)
set_tests_properties(ibvx_moved_test PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

# The functions of verbs that this program defines have to be found before those of libibverbs
add_executable(ibvx_limit_test test/ibvx_limit_test.c)
set_target_properties(ibvx_limit_test PROPERTIES ENABLE_EXPORTS ON)
target_link_libraries(ibvx_limit_test PRIVATE ibvx ${CMAKE_DL_LIBS})
add_test(NAME ibvx_limit_cache COMMAND ibvx_limit_test)
set_tests_properties(ibvx_limit_cache PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR};IBVX_RCACHE_LIMIT=8")
add_test(NAME ibvx_limit_system COMMAND ibvx_limit_test system)
set_tests_properties(ibvx_limit_system PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

add_executable(ibvx_budget_test test/ibvx_budget_test.c)
target_link_libraries(ibvx_budget_test PRIVATE ibvx)
# Receive buffers per peer, with an eager threshold of 64 KiB (slots of 65544 bytes) and the send pool of 16 buffers (1 MiB): the budget decides
# how many receive buffers are left for each peer, between 8 and 128
set(IBVX_BUDGET_ENV "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR};IBVX_RNDV_THRESHOLD=65536;IBVX_BUFFERS_RECV=0")
add_test(NAME ibvx_budget_2_mib COMMAND ibvx_budget_test 15)
set_tests_properties(ibvx_budget_2_mib PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "${IBVX_BUDGET_ENV};IBVX_MEMORY_BUDGET=2")
add_test(NAME ibvx_budget_too_small COMMAND ibvx_budget_test 8)
set_tests_properties(ibvx_budget_too_small PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "${IBVX_BUDGET_ENV};IBVX_MEMORY_BUDGET=1")
add_test(NAME ibvx_budget_3_processes COMMAND ibvx_budget_test 15 3)
set_tests_properties(ibvx_budget_3_processes PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "${IBVX_BUDGET_ENV};IBVX_MEMORY_BUDGET=3")
add_test(NAME ibvx_budget_fixed COMMAND ibvx_budget_test 20)
set_tests_properties(ibvx_budget_fixed PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "${IBVX_BUDGET_ENV};IBVX_BUFFERS_RECV=20;IBVX_MEMORY_BUDGET=1")
add_test(NAME ibvx_budget_maximum COMMAND ibvx_budget_test 40)
set_tests_properties(ibvx_budget_maximum PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "${IBVX_BUDGET_ENV};IBVX_BUFFERS_RECV_MAX=40;IBVX_MEMORY_BUDGET=256")

# 39 small messages through a pool of control messages of 16 buffers (without inline data): the pool runs out and the sender waits for a buffer to come back
add_test(NAME ibvx_budget_small_control_pool COMMAND ibvx_budget_test 40)
set_tests_properties(ibvx_budget_small_control_pool PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "${IBVX_BUDGET_ENV};IBVX_BUFFERS_RECV_MAX=40;IBVX_MEMORY_BUDGET=256;IBVX_INLINE_DATA=-1;IBVX_BUFFERS_CONTROL=16")

add_executable(ibvx_order_test test/ibvx_order_test.c)
target_link_libraries(ibvx_order_test PRIVATE ibvx)
add_test(NAME ibvx_order_test COMMAND ibvx_order_test)
set_tests_properties(ibvx_order_test PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

add_executable(ibvx_control_test test/ibvx_control_test.c)
target_link_libraries(ibvx_control_test PRIVATE ibvx)
# The control messages of the rendezvous and of the synchronous sends do not use the buffers of the send pool: without inline data (the first one)
# they have a pool of their own, and with it (the second one) they need no buffer
add_test(NAME ibvx_control_noinline COMMAND ibvx_control_test)
set_tests_properties(ibvx_control_noinline PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR};IBVX_INLINE_DATA=-1")
add_test(NAME ibvx_control_inline COMMAND ibvx_control_test)
set_tests_properties(ibvx_control_inline PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")
# The other tests of two processes again without inline data: every small message goes through the pool of control messages
foreach(t ibvx_sync_test ibvx_sink_test ibvx_try_test ibvx_order_test)
	add_test(NAME ${t}_noinline COMMAND ${t})
	set_tests_properties(${t}_noinline PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR};IBVX_INLINE_DATA=-1")
endforeach()

add_executable(ibvx_unexpected_test test/ibvx_unexpected_test.c)
target_link_libraries(ibvx_unexpected_test PRIVATE ibvx)
add_test(NAME ibvx_unexpected_test COMMAND ibvx_unexpected_test)
set_tests_properties(ibvx_unexpected_test PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

add_executable(ibvx_try_test test/ibvx_try_test.c)
target_link_libraries(ibvx_try_test PRIVATE ibvx)
add_test(NAME ibvx_try_test COMMAND ibvx_try_test)
set_tests_properties(ibvx_try_test PROPERTIES TIMEOUT 150 SKIP_RETURN_CODE 77 ENVIRONMENT "IBVX_HOME=${CMAKE_CURRENT_SOURCE_DIR}")

# IBVX_HOME/etc/ibvx.conf is where the library looks for its configuration file
install(TARGETS ibvx LIBRARY DESTINATION ${CMAKE_INSTALL_LIBDIR})
install(TARGETS ibvx_hello_world ibvx_pingpong ibvx_eagerbench RUNTIME DESTINATION bin)
install(PROGRAMS test/runIBVX.sh DESTINATION bin)
install(FILES include/ibvx.h DESTINATION include)
install(FILES etc/ibvx.conf DESTINATION etc)
