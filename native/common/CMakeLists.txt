# Code that several devices share. Each device library gets its own copy of it (static, hidden symbols).
find_package(Threads REQUIRED)

# Pool of the buffers of the non-blocking operations of the devices that copy the data (mpidev, mxdev, psmdev, mxmdev)
add_library(fmpj_copy_pool STATIC fmpj_copy_pool.c)
set_target_properties(fmpj_copy_pool PROPERTIES POSITION_INDEPENDENT_CODE ON C_VISIBILITY_PRESET hidden)
target_include_directories(fmpj_copy_pool PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(fmpj_copy_pool PUBLIC Threads::Threads)

# The tests need no hardware: one run per configuration of the environment
add_executable(copy_pool_test test/copy_pool_test.c)
target_link_libraries(copy_pool_test PRIVATE fmpj_copy_pool)
add_test(NAME copy_pool_default COMMAND copy_pool_test default)
add_test(NAME copy_pool_small COMMAND copy_pool_test small)
set_tests_properties(copy_pool_small PROPERTIES ENVIRONMENT "FMPJ_COPY_POOL_MAX_BYTES=1M;FMPJ_COPY_POOL_MAX_BUFFER=256K")
add_test(NAME copy_pool_off COMMAND copy_pool_test off)
set_tests_properties(copy_pool_off PROPERTIES ENVIRONMENT "FMPJ_COPY_POOL=0")
# With unusable values the defaults are used and the problem is reported; a regular expression replaces the exit status, so the failures
# of the checks are matched too
add_test(NAME copy_pool_invalid COMMAND copy_pool_test invalid)
set_tests_properties(copy_pool_invalid PROPERTIES
	ENVIRONMENT "FMPJ_COPY_POOL_MAX_BYTES=banana;FMPJ_COPY_POOL_MAX_BUFFER=12Q"
	PASS_REGULAR_EXPRESSION "ignoring FMPJ_COPY_POOL_MAX_BYTES=banana"
	FAIL_REGULAR_EXPRESSION "check failed|checks failed")
