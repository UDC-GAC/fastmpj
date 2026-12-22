/*
 * Test of the order of the messages from different sources (three processes, see ibvx_two_ranks.h): a receive or a probe from any source gets the
 * message that arrived first, whatever the rank of its sender. The messages of one source are always in order, but between sources the order is the
 * one of arrival, so that a process with a low rank cannot starve the others.
 *
 * Rank 0 receives. Two senders send one message each, in an order that the test forces: the first sender sends and then tells the second one,
 * which sends after it.
 */
#include "ibvx_two_ranks.h"

#define SMALL		50
#define CONTEXT		7
#define GO		90

/* Rank 0 waits until both messages are in the pool of buffers (a probe takes nothing) */
static void both_arrived(uint16_t tag)
{
	long end = now_ms() + 5000;

	while(now_ms() < end && !(IBV_Iprobe(1, tag, CONTEXT, NULL) == 1 && IBV_Iprobe(2, tag, CONTEXT, NULL) == 1))
		usleep(100);
}

/* first is the rank whose message is sent first, second the other one; how is how rank 0 takes them */
static void round_of(int first, int second, int how, uint16_t tag)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;
	int k;

	if(me == first)
	{
		memset(buf, 'a' + first, sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 0, tag, CONTEXT) == 0, "the first message is sent");
		CHECK(IBV_Send(buf, 1, second, GO, CONTEXT) == 0, "the other sender is told");
	}
	else if(me == second)
	{
		CHECK(IBV_Recv(buf, 1, first, GO, CONTEXT, NULL) == 0, "the first message has been sent");
		memset(buf, 'a' + second, sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 0, tag, CONTEXT) == 0, "the second message is sent");
	}
	else
	{
		both_arrived(tag);

		if(how == 0)
		{
			CHECK(IBV_Iprobe(IBVX_ANY_RANK, tag, CONTEXT, &st) == 1 && st.rankSrc == first, "a probe from any source finds the first that arrived");
		}

		for(k = 0; k < 2; k++)
		{
			int expected = k == 0 ? first : second;
			ibv_request_t req;

			memset(got, 0, sizeof(got));

			if(how == 1)
				CHECK(IBV_TryRecvEager(got, sizeof(got), IBVX_ANY_RANK, tag, CONTEXT, NULL, NULL, &st) == 1, "the fast path takes a message");
			else
				CHECK(IBV_Irecv(got, sizeof(got), IBVX_ANY_RANK, tag, CONTEXT, &req) == 0 && IBV_Wait(&req, &st) == 0, "a receive from any source");

			CHECK(st.rankSrc == expected && all_equal(got, SMALL, 'a' + expected), k == 0 ? "the message that arrived first comes first" : "and then the other");
		}
	}
}

static void scenarios(void)
{
	int how;

	for(how = 0; how < 3; how++)
	{
		round_of(2, 1, how, 10 + 2 * how);
		IBV_Barrier();
		round_of(1, 2, how, 11 + 2 * how);
		IBV_Barrier();
	}
}

int main(void)
{
	return ibvx_ranks(3, scenarios);
}
