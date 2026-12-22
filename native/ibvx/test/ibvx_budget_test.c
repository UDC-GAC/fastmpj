/*
 * Test of the size of the receive pools in a real run (see ibvx_two_ranks.h): the number of receive buffers per peer that a process uses is the one that
 * the memory budget gives, or the fixed one that was asked for, and the pools work. Usage: ibvx_budget_test <expected buffers> [processes];
 * ctest runs it with different settings in the environment.
 */
#include "ibvx_two_ranks.h"

#define CONTEXT		7
#define MARK		99

static int expected = 0;
static int nranks = 2;

static void scenarios(void)
{
	static unsigned char buf[16], got[16];
	int i, ok = 1;

	CHECK(IBV_RecvBuffersPerPeer() == expected, "the receive buffers per peer are the expected number");

	/* The sender fills the pool of the receiver without being drained: one message less than the buffers, and a mark that needs the last one */
	if(me == 0)
	{
		for(i = 0; i < expected - 1; i++)
		{
			memset(buf, 'a' + i % 26, sizeof(buf));

			if(IBV_Send(buf, sizeof(buf), 1, 1, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(IBV_Send(buf, 1, 1, MARK, CONTEXT) == 0 && ok, "the sender fills the pool of the receiver");
	}
	else if(me == 1)
	{
		CHECK(IBV_Recv(got, 1, 0, MARK, CONTEXT, NULL) == 0, "the mark arrives after the messages: the pool held them all");

		for(i = 0; i < expected - 1; i++)
		{
			memset(got, 0, sizeof(got));

			if(IBV_Recv(got, sizeof(got), 0, 1, CONTEXT, NULL) != 0 || !all_equal(got, sizeof(got), 'a' + i % 26))
				ok = 0;
		}

		CHECK(ok, "and they are received in order");
	}
}

int main(int argc, char **argv)
{
	if(argc < 2)
	{
		fprintf(stderr, "usage: ibvx_budget_test <expected buffers> [processes]\n");
		return 2;
	}

	expected = atoi(argv[1]);

	if(argc > 2)
		nranks = atoi(argv[2]);

	return ibvx_ranks(nranks, scenarios);
}
