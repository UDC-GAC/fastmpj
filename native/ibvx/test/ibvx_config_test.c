/*
 * Tests of the size of the pools of buffers (no RDMA device needed): how many receive buffers each peer gets from a memory budget, and how the
 * settings that control it are read and checked.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

int ComputeRecvBuffers(uint64_t budgetBytes,int sendBuffers,uint32_t slotBytes,int peers,int minBuffers,int maxBuffers);
void checkEnvironment();
extern int buffers_send_num, buffers_recv_num, buffers_recv_min, buffers_recv_max, memory_budget_mb, buffers_control_num, rndv_threshold;

static int failures = 0;

#define CHECK(cond, what) do { if(!(cond)) { fprintf(stderr, "FAILED: %s\n", what); failures++; } else fprintf(stderr, "ok: %s\n", what); } while(0)

#define SLOT	32776u
#define MB	(1024ull * 1024ull)

static void computation(void)
{
	uint64_t send = 64ull * SLOT;

	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 1, 8, 128) == 128, "a job of two processes gets the maximum");
	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 99, 8, 128) == 82, "a budget shared among 99 peers: what is left after the send pool, divided, rounded down");
	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 1000, 8, 128) == 8, "1000 peers: 8 (8.12 rounded down)");
	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 5000, 8, 128) == 8, "5000 peers: the minimum, even if the budget is not enough");
	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 0, 8, 128) == 128, "no peers: the maximum");
	CHECK(ComputeRecvBuffers(send - 1, 64, SLOT, 4, 8, 128) == 8, "a budget below the send pool: the minimum");
	CHECK(ComputeRecvBuffers(send + 4ull * 10 * SLOT, 64, SLOT, 4, 8, 128) == 10, "exactly 10 buffers for each of 4 peers");
	CHECK(ComputeRecvBuffers(send + 4ull * 10 * SLOT - 1, 64, SLOT, 4, 8, 128) == 9, "one byte less: 9");
	CHECK(ComputeRecvBuffers(send + 4ull * 500 * SLOT, 64, SLOT, 4, 8, 128) == 128, "more than the maximum: the maximum");
	CHECK(ComputeRecvBuffers(send + 4ull * 10 * SLOT, 128, SLOT, 4, 8, 128) == 8, "a larger send pool leaves less for the receive buffers");
	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 99, 100, 90) == 100, "a maximum below the minimum: the minimum");
	CHECK(ComputeRecvBuffers(256 * MB, 64, SLOT, 99, 8, 128) >= ComputeRecvBuffers(256 * MB, 64, SLOT, 100, 8, 128), "more peers never give more buffers");
}

static void settings(void)
{
	CHECK(buffers_recv_num == 0 && buffers_recv_min == 8 && buffers_recv_max == 128 && memory_budget_mb == 256, "the defaults: automatic, 8 to 128 buffers, 256 MB");

	setenv("IBVX_MEMORY_BUDGET", "64", 1);
	setenv("IBVX_BUFFERS_RECV_MIN", "16", 1);
	setenv("IBVX_BUFFERS_RECV_MAX", "32", 1);
	checkEnvironment();
	CHECK(memory_budget_mb == 64 && buffers_recv_min == 16 && buffers_recv_max == 32 && buffers_recv_num == 0, "valid values are taken");

	setenv("IBVX_BUFFERS_RECV", "20", 1);
	checkEnvironment();
	CHECK(buffers_recv_num == 20, "a fixed number of receive buffers is taken (it disables the budget)");

	setenv("IBVX_BUFFERS_RECV", "3", 1);
	checkEnvironment();
	CHECK(buffers_recv_num == 0, "a fixed number that is too small goes back to automatic");

	setenv("IBVX_BUFFERS_RECV", "0", 1);
	setenv("IBVX_MEMORY_BUDGET", "0", 1);
	checkEnvironment();
	CHECK(memory_budget_mb == 256, "a budget of 0 goes back to the default");

	setenv("IBVX_MEMORY_BUDGET", "64", 1);
	setenv("IBVX_BUFFERS_RECV_MIN", "5", 1);
	checkEnvironment();
	CHECK(buffers_recv_min == 8, "a minimum below 8 goes back to 8");

	setenv("IBVX_BUFFERS_RECV_MIN", "40", 1);
	setenv("IBVX_BUFFERS_RECV_MAX", "20", 1);
	checkEnvironment();
	CHECK(buffers_recv_min == 40 && buffers_recv_max == 40, "a maximum below the minimum is raised to it");

	setenv("IBVX_BUFFERS_RECV_MIN", "8", 1);
	setenv("IBVX_BUFFERS_RECV_MAX", "99999", 1);
	checkEnvironment();
	CHECK(buffers_recv_max == 128, "a maximum that is too large goes back to the default");

	CHECK(buffers_control_num == 512, "the pool of control messages has 512 buffers by default");
	setenv("IBVX_BUFFERS_CONTROL", "100", 1);
	checkEnvironment();
	CHECK(buffers_control_num == 100, "a size for the pool of control messages is taken");
	setenv("IBVX_BUFFERS_CONTROL", "0", 1);
	checkEnvironment();
	CHECK(buffers_control_num == 0, "0 means no pool of control messages");
	setenv("IBVX_BUFFERS_CONTROL", "5", 1);
	checkEnvironment();
	CHECK(buffers_control_num == 512, "a size that is too small goes back to the default");
}

/*
 * The rendezvous threshold is also the size of the buffers of the pools minus the header, and the messages of the rendezvous protocol (the reply is the
 * largest: 32 bytes with its header of 8) travel in them, so it cannot be smaller than 24 bytes. The upper limit keeps the memory of the pools in check.
 * FastMPJ's IBVDevice has the same two limits, because it has to know the threshold that IBVX uses (IBVDeviceLimitsTest).
 */
static void rendezvousThreshold(void)
{
	static const struct { const char *value; int expected; const char *what; } cases[] = {
		{"65536",   65536,  "a threshold inside the range is taken"},
		{"24",      24,     "the smallest threshold that holds the reply of the rendezvous protocol is taken"},
		{"23",      24,     "23 bytes is raised to 24 (the reply of the rendezvous protocol would not fit in a buffer)"},
		{"16",      24,     "16 bytes is raised to 24 too"},
		{"1",       24,     "1 byte is raised to 24"},
		{"262144",  262144, "the largest threshold is taken"},
		{"262145",  262144, "262145 bytes is lowered to 262144"},
		{"1048576", 262144, "1 MiB is lowered to 262144"},
		{"0",       32768,  "0 goes back to the default"},
		{"-5",      32768,  "a negative value goes back to the default"},
	};

	for(unsigned i = 0; i < sizeof(cases) / sizeof(cases[0]); i++)
	{
		setenv("IBVX_RNDV_THRESHOLD", cases[i].value, 1);
		checkEnvironment();
		CHECK(rndv_threshold == cases[i].expected, cases[i].what);
	}

	unsetenv("IBVX_RNDV_THRESHOLD");
}

int main(void)
{
	computation();
	settings();
	rendezvousThreshold();
	return failures == 0 ? 0 : 1;
}
