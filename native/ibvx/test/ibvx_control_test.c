/*
 * Test of the control messages (three processes, see ibvx_two_ranks.h): the answers of the rendezvous protocol, and the acknowledgements of the
 * synchronous sends, are small messages that must not depend on the pool of buffers for data. Rank 1 does not receive for a few seconds, so
 * the messages that rank 0 sent to it fill the send pool of rank 0 (they wait for the receiver); at that moment rank 2 sends a large message to
 * rank 0, which needs an answer from rank 0, and a small synchronous message, which needs an acknowledgement. Both have to finish while rank 1 is
 * still away.
 *
 * Without inline data (IBVX_INLINE_DATA=-1) a control message needs a buffer: a pool of its own gives it one. With inline data it needs none.
 * The harness gives the send pool 16 buffers and each receive pool 8.
 */
#include "ibvx_two_ranks.h"

#define CONTEXT		7
#define SLEEP_MS	4000
#define LIMIT_MS	2500
#define DATA		100
#define LARGE		20000
/* The receiver of rank 1 takes 8 messages, the 16 buffers of the send pool of rank 0 hold the others */
#define FLOOD		24

static void scenarios(void)
{
	static unsigned char buf[LARGE], got[LARGE];
	ibv_request_t req;
	int i, ok = 1;

	if(me == 1)
	{
		/* Away from the library: the receive buffers fill up and nothing is taken from them */
		usleep(SLEEP_MS * 1000);

		for(i = 0; i < FLOOD; i++)
			if(IBV_Recv(got, DATA, 0, 1, CONTEXT, NULL) != 0)
				ok = 0;

		CHECK(ok, "rank 1 receives the flood when it comes back");
	}
	else if(me == 0)
	{
		long start;

		memset(buf, 'f', DATA);

		for(i = 0; i < FLOOD; i++)
			if(IBV_Send(buf, DATA, 1, 1, CONTEXT) != 0)
				ok = 0;

		CHECK(ok, "rank 0 sent the flood");

		start = now_ms();
		CHECK(IBV_Irecv(got, LARGE, 2, 2, CONTEXT, &req) == 0 && IBV_Wait(&req, NULL) == 0 && all_equal(got, LARGE, 'g'), "the large message from rank 2 arrives");
		CHECK(now_ms() - start < LIMIT_MS, "rank 0 answered the rendezvous while its send pool was full");

		start = now_ms();
		CHECK(IBV_Recv(got, 8, 2, 3, CONTEXT, NULL) == 0, "the synchronous message from rank 2 is received");
		CHECK(now_ms() - start < LIMIT_MS, "rank 0 acknowledged it while its send pool was full");
	}
	else
	{
		long start;

		usleep(500 * 1000);
		memset(buf, 'g', sizeof(buf));
		start = now_ms();
		CHECK(IBV_Send(buf, LARGE, 0, 2, CONTEXT) == 0, "rank 2 sent the large message");
		CHECK(now_ms() - start < LIMIT_MS, "and it did not wait for rank 1");
		start = now_ms();
		CHECK(IBV_Ssend(buf, 8, 0, 3, CONTEXT) == 0, "rank 2 sent the synchronous message");
		CHECK(now_ms() - start < LIMIT_MS, "and it was acknowledged without waiting for rank 1");
	}
}

int main(void)
{
	return ibvx_ranks(3, scenarios);
}
