/*
 * Test of the messages that nobody has asked for (three processes, see ibvx_two_ranks.h): a receiver that wants a message that is behind many others
 * must not stop the senders. The pool of the receiver has 8 buffers for each sender, so the library has to take the messages out of the pool, into
 * memory of its own, to leave room for those that come after, and give them later in the order in which each source sent them.
 */
#include "ibvx_two_ranks.h"

#define CONTEXT		7
#define SMALL		100
#define LARGE		20000
#define MANY		300

/* The messages are sent in the opposite order to the one in which they are received, so all of them have to wait for the last one */
static void reverse_order(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	int tag, ok = 1;

	if(me == 1)
	{
		for(tag = MANY - 1; tag >= 0; tag--)
		{
			memset(buf, 'a' + tag % 26, sizeof(buf));
			buf[0] = tag & 0xFF;
			buf[1] = tag >> 8;

			if(IBV_Send(buf, sizeof(buf), 0, tag, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(ok, "rank 1 sent 300 messages in decreasing order of tags");
	}
	else if(me == 0)
	{
		for(tag = 0; tag < MANY; tag++)
		{
			memset(got, 0, sizeof(got));

			if(IBV_Recv(got, sizeof(got), 1, tag, CONTEXT, NULL) != 0 || got[0] != (tag & 0xFF) || got[1] != (tag >> 8) || !all_equal(got + 2, SMALL - 2, 'a' + tag % 26))
				ok = 0;
		}

		CHECK(ok, "rank 0 received them in increasing order of tags, each one whole");
	}
}

/* The messages of the same tag wait for another one with a different tag: they come out in the order in which they were sent */
static void same_tag(void)
{
	enum { N = 100 };
	static unsigned char buf[SMALL], got[SMALL];
	int i, ok = 1;

	if(me == 1)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 0, sizeof(buf));
			buf[0] = i;

			if(IBV_Send(buf, sizeof(buf), 0, 5, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(IBV_Send(buf, 1, 0, 6, CONTEXT) == 0 && ok, "rank 1 sent 100 messages with a tag and one with another");
	}
	else if(me == 0)
	{
		CHECK(IBV_Recv(got, 1, 1, 6, CONTEXT, NULL) == 0, "the last one arrives first of all");

		for(i = 0; i < N; i++)
			if(IBV_Recv(got, sizeof(got), 1, 5, CONTEXT, NULL) != 0 || got[0] != i)
				ok = 0;

		CHECK(ok, "the 100 messages come in order");
	}
}

/* Messages that start a rendezvous wait too, and the large ones are received after the small ones that were sent later */
static void with_rendezvous(void)
{
	static unsigned char small[SMALL], got[SMALL], large[4][LARGE], big[LARGE];
	ibv_request_t sent[4];
	int i, ok = 1;

	if(me == 1)
	{
		for(i = 0; i < 4; i++)
		{
			memset(large[i], 'p' + i, LARGE);

			if(IBV_Isend(large[i], LARGE, 0, 20 + i, CONTEXT, &sent[i]) != 0)
				ok = 0;
		}

		/* The buffers of the large messages are used until the receiver has them */
		for(i = 0; i < 30; i++)
		{
			memset(small, 'a' + i, sizeof(small));

			if(IBV_Send(small, sizeof(small), 0, 30, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(ok, "rank 1 sent 4 large messages and 30 small ones");

		for(i = 0; i < 4; i++)
			ok &= IBV_Wait(&sent[i], NULL) == 0;

		CHECK(ok, "the large sends complete");
	}
	else if(me == 0)
	{
		for(i = 0; i < 30; i++)
		{
			memset(got, 0, sizeof(got));

			if(IBV_Recv(got, sizeof(got), 1, 30, CONTEXT, NULL) != 0 || !all_equal(got, SMALL, 'a' + i))
				ok = 0;
		}

		CHECK(ok, "rank 0 received the 30 small messages");

		for(i = 3; i >= 0; i--)
		{
			memset(big, 0, sizeof(big));

			if(IBV_Recv(big, sizeof(big), 1, 20 + i, CONTEXT, NULL) != 0 || !all_equal(big, LARGE, 'p' + i))
				ok = 0;
		}

		CHECK(ok, "and then the 4 large ones, in the opposite order");
	}
}

/*
 * The messages that were copied out of the pool are the oldest, and the receiver takes first the newest ones, so that the last message of the list
 * is one of the copies when it is taken; then the list is empty and a new message must be found.
 */
static void copies_at_the_end(void)
{
	enum { N = 6 };
	static unsigned char buf[SMALL], got[SMALL];
	int i, ok = 1;

	if(me == 1)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 'k' + i, sizeof(buf));

			if(IBV_Send(buf, sizeof(buf), 0, 60 + i, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(IBV_Send(buf, 1, 0, 66, CONTEXT) == 0 && ok, "rank 1 sent 6 messages and a mark");
		/* Not IBV_Barrier: its message would be the last one of the list while the others are taken */
		CHECK(IBV_Recv(got, 1, 0, 68, CONTEXT, NULL) == 0, "rank 0 says that it has taken them");
		memset(buf, 'z', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 0, 67, CONTEXT) == 0, "and a message after all of them were taken");
	}
	else if(me == 0)
	{
		CHECK(IBV_Recv(got, 1, 1, 66, CONTEXT, NULL) == 0, "the mark arrives");

		for(i = N - 1; i >= 0; i--)
		{
			memset(got, 0, sizeof(got));

			if(IBV_Recv(got, sizeof(got), 1, 60 + i, CONTEXT, NULL) != 0 || !all_equal(got, SMALL, 'k' + i))
				ok = 0;
		}

		CHECK(ok, "the six messages are taken from the newest to the oldest");
		CHECK(IBV_Send(got, 1, 1, 68, CONTEXT) == 0, "rank 0 tells rank 1");
		memset(got, 0, sizeof(got));
		CHECK(IBV_Recv(got, sizeof(got), 1, 67, CONTEXT, NULL) == 0 && all_equal(got, SMALL, 'z'), "and a message that arrives after the list was empty is found");
	}
}

/* From any source, with two senders that have more messages than buffers: each source in its own order */
static void any_source(void)
{
	enum { N = 60 };
	static unsigned char buf[SMALL], got[SMALL];
	int next[3] = {0, 0, 0};
	int i, ok = 1;

	if(me != 0)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 0, sizeof(buf));
			buf[0] = i;

			if(IBV_Send(buf, sizeof(buf), 0, 40, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(ok, "a sender sent 60 messages");
		CHECK(IBV_Send(buf, 1, 0, 41, CONTEXT) == 0, "and a last one with another tag");
	}
	else
	{
		/* Both marks first: everything else is waiting */
		CHECK(IBV_Recv(got, 1, 1, 41, CONTEXT, NULL) == 0 && IBV_Recv(got, 1, 2, 41, CONTEXT, NULL) == 0, "the marks of both senders arrive");

		for(i = 0; i < 2 * N; i++)
		{
			ibv_status_t st;

			if(IBV_Recv(got, sizeof(got), IBVX_ANY_RANK, 40, CONTEXT, &st) != 0 || st.rankSrc < 1 || st.rankSrc > 2 || got[0] != next[st.rankSrc]++)
				ok = 0;
		}

		CHECK(ok && next[1] == N && next[2] == N, "120 messages from any source, those of each sender in the order that it sent them");
	}
}

static void scenarios(void)
{
	reverse_order();
	IBV_Barrier();
	same_tag();
	IBV_Barrier();
	with_rendezvous();
	IBV_Barrier();
	copies_at_the_end();
	IBV_Barrier();
	any_source();
}

int main(void)
{
	return ibvx_ranks(3, scenarios);
}
