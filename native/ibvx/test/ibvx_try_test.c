/*
 * Tests of IBV_TryRecvEager between two processes (see ibvx_two_ranks.h): it takes an eager message that is already in the pool of buffers and
 * matches, copies it to the buffer and returns 1, without creating a request. In every other case it returns 0 and takes nothing, so that the
 * ordinary receive that comes next finds the message as if the call had never been made.
 *
 * A message is "there" when the receiver has received the one that the sender sent after it (the messages of one process arrive in order).
 */
#include "ibvx_two_ranks.h"

#define SMALL		100
#define LARGE		20000
#define CONTEXT		7
#define MARK		99
#define POISON		0xEE

#define TRY(buffer, size, src, tag, ctx, st) IBV_TryRecvEager(buffer, size, src, tag, ctx, NULL, NULL, st)

typedef struct
{
	int calls;
	uint32_t bytes;
	unsigned char data[SMALL];
} sink_record;

static void record_sink(void *arg, const void *data, uint32_t bytes)
{
	sink_record *r = arg;

	r->calls++;
	r->bytes = bytes;
	memcpy(r->data, data, bytes);
}

/* The sender tells that everything before has been sent, the receiver waits for it: then those messages are in the pool */
static void mark_sent(void)
{
	unsigned char b = 0;

	CHECK(IBV_Send(&b, 1, 1, MARK, CONTEXT) == 0, "the mark is sent");
}

static void wait_mark(void)
{
	unsigned char b;

	CHECK(IBV_Recv(&b, 1, 0, MARK, CONTEXT, NULL) == 0, "the mark arrives, and the messages before it too");
}

static void already_arrived(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'a', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 1, CONTEXT) == 0, "Send");
		mark_sent();
	}
	else
	{
		wait_mark();
		memset(got, POISON, sizeof(got));
		memset(&st, 0xFF, sizeof(st));
		CHECK(TRY(got, sizeof(got), 0, 1, CONTEXT, &st) == 1, "the message that is there is taken");
		CHECK(all_equal(got, SMALL, 'a'), "the data are in the buffer");
		CHECK(st.rankSrc == 0 && st.tag == 1 && st.bytes == SMALL && st.msg_bytes == SMALL && st.objects == 0, "the status");
		CHECK(TRY(got, sizeof(got), 0, 1, CONTEXT, &st) == 0, "and it is not there any more");
	}
}

/* Nothing is taken when nothing matches, and what was there is still for the receive that comes later */
static void no_match(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'b', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 2, CONTEXT) == 0, "Send");
		mark_sent();
	}
	else
	{
		wait_mark();
		memset(got, POISON, sizeof(got));
		CHECK(TRY(got, sizeof(got), 0, 3, CONTEXT, &st) == 0, "another tag does not match");
		CHECK(TRY(got, sizeof(got), 0, 2, CONTEXT + 1, &st) == 0, "another context does not match");
		CHECK(TRY(got, sizeof(got), 1, 2, CONTEXT, &st) == 0, "a receive from itself does not take it");
		CHECK(all_equal(got, sizeof(got), POISON), "the buffer is not written");
		CHECK(IBV_Recv(got, sizeof(got), 0, 2, CONTEXT, &st) == 0 && st.bytes == SMALL && all_equal(got, SMALL, 'b'), "the ordinary receive gets the message");
	}
}

static void not_yet(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;
	long end = now_ms() + 3000;
	int rc = 0;

	if(me == 0)
	{
		IBV_Barrier();
		memset(buf, 'c', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 4, CONTEXT) == 0, "Send");
	}
	else
	{
		CHECK(TRY(got, sizeof(got), 0, 4, CONTEXT, &st) == 0, "nothing has been sent yet");
		IBV_Barrier();

		/* Sooner or later the message is there: the call polls the network itself */
		while(rc == 0 && now_ms() < end)
			rc = TRY(got, sizeof(got), IBVX_ANY_RANK, IBVX_ANY_TAG, CONTEXT, &st);

		CHECK(rc == 1 && st.rankSrc == 0 && st.tag == 4 && st.bytes == SMALL && all_equal(got, SMALL, 'c'), "the message is taken when it arrives (any source, any tag)");
	}
}

/* A message that is longer than the room is truncated, and that is told when the receive completes: the fast path leaves it to the ordinary one */
static void truncated(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'd', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 5, CONTEXT) == 0, "Send");
		mark_sent();
	}
	else
	{
		wait_mark();
		memset(got, POISON, sizeof(got));
		CHECK(TRY(got, 40, 0, 5, CONTEXT, &st) == 0, "room for 40 bytes of 100: not taken");
		CHECK(all_equal(got, sizeof(got), POISON), "the buffer is not written");
		CHECK(IBV_Recv(got, 40, 0, 5, CONTEXT, &st) == 0 && st.bytes == 40 && st.msg_bytes == SMALL && all_equal(got, 40, 'd'), "the ordinary receive truncates it");
	}
}

static void rendezvous(void)
{
	static unsigned char buf[LARGE], got[LARGE];
	ibv_status_t st;

	if(me == 0)
	{
		ibv_request_t s;

		memset(buf, 'e', sizeof(buf));
		CHECK(IBV_Isend(buf, sizeof(buf), 1, 6, CONTEXT, &s) == 0, "Isend of a large message");
		mark_sent();
		CHECK(IBV_Wait(&s, NULL) == 0, "it completes when the receiver takes it");
	}
	else
	{
		wait_mark();
		memset(got, POISON, sizeof(got));
		CHECK(TRY(got, sizeof(got), 0, 6, CONTEXT, &st) == 0, "a rendezvous start is not an eager message");
		CHECK(IBV_Recv(got, sizeof(got), 0, 6, CONTEXT, &st) == 0 && st.bytes == LARGE && all_equal(got, LARGE, 'e'), "the ordinary receive completes the rendezvous");
	}
}

/* The messages of a process with the same tag and context are taken in the order that they were sent */
static void in_order(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;
	int i, ok = 1;

	if(me == 0)
	{
		for(i = 0; i < 5; i++)
		{
			memset(buf, 'f' + i, sizeof(buf));
			CHECK(IBV_Send(buf, sizeof(buf), 1, 7, CONTEXT) == 0, "Send");
		}

		mark_sent();
	}
	else
	{
		wait_mark();

		for(i = 0; i < 5; i++)
		{
			memset(got, POISON, sizeof(got));

			if(TRY(got, sizeof(got), 0, 7, CONTEXT, &st) != 1 || !all_equal(got, SMALL, 'f' + i))
				ok = 0;
		}

		CHECK(ok, "five messages, in order");
	}
}

/* A synchronous send completes when the receiver takes the message, also through the fast path */
static void synchronous(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 0)
	{
		ibv_request_t s;

		memset(buf, 'p', sizeof(buf));
		CHECK(IBV_Issend(buf, sizeof(buf), 1, 8, CONTEXT, &s) == 0, "Issend");
		IBV_Barrier();
		CHECK(IBV_Wait(&s, NULL) == 0, "the Issend completes");
	}
	else
	{
		long end = now_ms() + 3000;
		int rc = 0;

		memset(got, POISON, sizeof(got));

		while(rc == 0 && now_ms() < end)
			rc = TRY(got, sizeof(got), 0, 8, CONTEXT, &st);

		CHECK(rc == 1 && all_equal(got, SMALL, 'p'), "the synchronous message is taken");
		IBV_Barrier();
	}
}

static void objects(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;
	ibv_request_t s;

	if(me == 0)
	{
		memset(buf, 'q', sizeof(buf));
		CHECK(IBV_IsendObjects(buf, sizeof(buf), 5, 1, 9, CONTEXT, &s) == 0 && IBV_Wait(&s, NULL) == 0, "IsendObjects");
		mark_sent();
	}
	else
	{
		wait_mark();
		memset(got, POISON, sizeof(got));
		CHECK(TRY(got, sizeof(got), 0, 9, CONTEXT, &st) == 1 && st.bytes == SMALL && st.objects == 5 && all_equal(got, SMALL, 'q'), "the objects message is taken, with its number of objects");
	}
}

/* A message that the process sent to itself comes before the ones from the network for a receive from any source */
static void self(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;
	ibv_request_t s, r;

	if(me == 0)
	{
		memset(buf, 'r', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 10, CONTEXT) == 0, "Send");
		mark_sent();
	}
	else
	{
		wait_mark();
		memset(buf, 's', sizeof(buf));
		CHECK(IBV_Isend(buf, sizeof(buf), 1, 10, CONTEXT, &s) == 0, "Isend to itself");
		memset(got, POISON, sizeof(got));
		CHECK(TRY(got, sizeof(got), IBVX_ANY_RANK, 10, CONTEXT, &st) == 0, "a message to itself is waiting: the ordinary receive decides");
		CHECK(IBV_Irecv(got, sizeof(got), IBVX_ANY_RANK, 10, CONTEXT, &r) == 0 && IBV_Wait(&r, &st) == 0 && st.rankSrc == 1 && all_equal(got, SMALL, 's'), "it gets the message to itself");
		CHECK(IBV_Wait(&s, NULL) == 0, "the send completes");
		CHECK(TRY(got, sizeof(got), IBVX_ANY_RANK, 10, CONTEXT, &st) == 1 && st.rankSrc == 0 && all_equal(got, SMALL, 'r'), "then the one from the network is taken");
	}
}

/* Messages with several tags are taken from the middle of what has arrived, each tag in the order that it was sent: the one taken leaves no hole */
static void mixed_tags(void)
{
	enum { N = 7 };
	static unsigned char buf[SMALL], got[SMALL];
	/* Index of every message in the order that it was sent, and the order in which the receiver takes them (a tag that is repeated gives the oldest first) */
	static const int sent[N] = {20, 21, 22, 23, 20, 21, 22};
	static const int take[N] = {21, 22, 23, 20, 20, 21, 22};
	ibv_status_t st;
	int i, k, ok = 1;

	if(me == 0)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 'A' + i, sizeof(buf));
			CHECK(IBV_Send(buf, sizeof(buf), 1, sent[i], CONTEXT) == 0, "Send");
		}

		mark_sent();
	}
	else
	{
		int taken[N] = {0};

		wait_mark();

		for(i = 0; i < N; i++)
		{
			int expected = -1;

			for(k = 0; k < N && expected < 0; k++)
				if(sent[k] == take[i] && !taken[k])
					expected = k;

			taken[expected] = 1;
			memset(got, POISON, sizeof(got));

			if(TRY(got, sizeof(got), 0, take[i], CONTEXT, &st) != 1 || st.tag != take[i] || !all_equal(got, SMALL, 'A' + expected))
				ok = 0;
		}

		CHECK(ok, "seven messages of four tags, taken out of order of tags and in order of sending within each tag");
		CHECK(TRY(got, sizeof(got), 0, IBVX_ANY_TAG, CONTEXT, &st) == 0, "nothing is left");
	}
}

/* Every buffer of the pool of the receiver holds an eager message of the largest size (the threshold, 4096 bytes) with its own content: the buffers do not overlap */
static void full_buffers(void)
{
	enum { LARGEST = 4096, N = 7 };
	static unsigned char buf[LARGEST], got[LARGEST];
	ibv_status_t st;
	int i, ok = 1;

	if(me == 0)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 'a' + i, sizeof(buf));
			buf[0] = 'A' + i;
			buf[sizeof(buf) - 1] = 'Z' - i;

			if(IBV_Send(buf, sizeof(buf), 1, 30 + i, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(ok, "seven messages of the largest eager size");
		mark_sent();
	}
	else
	{
		wait_mark();

		for(i = N - 1; i >= 0; i--)
		{
			memset(got, POISON, sizeof(got));

			if(TRY(got, sizeof(got), 0, 30 + i, CONTEXT, &st) != 1 || st.bytes != LARGEST || got[0] != 'A' + i || got[LARGEST - 1] != 'Z' - i || !all_equal(got + 1, LARGEST - 2, 'a' + i))
				ok = 0;
		}

		CHECK(ok, "each one arrived whole, with the content of its own");
	}
}

/* More messages than buffers has the pool: taking a message gives its buffer back, or the sender would wait for ever */
static void many(void)
{
	enum { N = 100 };
	static unsigned char buf[SMALL];
	unsigned char got[SMALL];
	ibv_status_t st;
	int i, ok = 1;

	if(me == 0)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 'a' + i % 26, sizeof(buf));

			if(IBV_Send(buf, sizeof(buf), 1, 11, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(ok, "100 sends");
	}
	else
	{
		for(i = 0; i < N; i++)
		{
			long end = now_ms() + 5000;
			int rc = 0;

			memset(got, POISON, sizeof(got));

			while(rc == 0 && now_ms() < end)
				rc = TRY(got, sizeof(got), 0, 11, CONTEXT, &st);

			if(rc != 1 || !all_equal(got, SMALL, 'a' + i % 26))
				ok = 0;
		}

		CHECK(ok, "100 messages, in order");
	}
}

/* The data go to the sink, once, and the buffer is not touched */
static void with_sink(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 't', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 12, CONTEXT) == 0, "Send");
		mark_sent();
	}
	else
	{
		wait_mark();
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_TryRecvEager(got, sizeof(got), 0, 12, CONTEXT, record_sink, &rec, &st) == 1, "the message is taken");
		CHECK(rec.calls == 1 && rec.bytes == SMALL && all_equal(rec.data, SMALL, 't') && all_equal(got, sizeof(got), POISON), "the sink gets the data, once, and the buffer is not written");
		CHECK(st.bytes == SMALL && st.tag == 12, "the status");
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_TryRecvEager(got, sizeof(got), 0, 12, CONTEXT, record_sink, &rec, &st) == 0 && rec.calls == 0, "when nothing is there the sink is not called");
	}
}

/* The messages come from the rank 1 and the receiver is the rank 0: the source is not always 0 */
static void from_rank_one(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 1)
	{
		memset(buf, 'u', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 0, 13, CONTEXT) == 0 && IBV_Send(buf, sizeof(buf), 0, 14, CONTEXT) == 0, "two sends");
		CHECK(IBV_Send(buf, 1, 0, MARK, CONTEXT) == 0, "the mark");
	}
	else
	{
		unsigned char b;

		CHECK(IBV_Recv(&b, 1, 1, MARK, CONTEXT, NULL) == 0, "the mark arrives");
		memset(got, POISON, sizeof(got));
		CHECK(TRY(got, sizeof(got), IBVX_ANY_RANK, 13, CONTEXT, &st) == 1 && st.rankSrc == 1 && st.tag == 13 && all_equal(got, SMALL, 'u'), "from any source: the rank 1");
		CHECK(TRY(got, sizeof(got), 1, IBVX_ANY_TAG, CONTEXT, &st) == 1 && st.rankSrc == 1 && st.tag == 14, "from the rank 1 with any tag");
	}
}

static void scenarios(void)
{
	already_arrived();
	IBV_Barrier();
	no_match();
	IBV_Barrier();
	not_yet();
	IBV_Barrier();
	truncated();
	IBV_Barrier();
	rendezvous();
	IBV_Barrier();
	in_order();
	IBV_Barrier();
	synchronous();
	IBV_Barrier();
	objects();
	IBV_Barrier();
	self();
	IBV_Barrier();
	many();
	IBV_Barrier();
	with_sink();
	IBV_Barrier();
	from_rank_one();
	IBV_Barrier();
	mixed_tags();
	IBV_Barrier();
	full_buffers();
}

int main(void)
{
	return ibvx_two_ranks(scenarios);
}
