/*
 * Tests of IBV_IrecvSink between two processes (see ibvx_two_ranks.h): the receive has no buffer of its own, and the data of every message go to the
 * sink, once, at the moment that the receive completes: an eager message from the pool of buffers where it arrived, a rendezvous one from memory that
 * the library registers for it, and one that the process sent to itself from the buffer of the sender.
 */
#include "ibvx_two_ranks.h"

#define SMALL		100
#define LARGE		20000
#define CONTEXT		7
#define POISON		0xEE

typedef struct
{
	int calls;
	uint32_t bytes;
	unsigned char data[LARGE];
} sink_record;

static void record_sink(void *arg, const void *data, uint32_t bytes)
{
	sink_record *r = arg;

	r->calls++;
	r->bytes = bytes;
	memcpy(r->data, data, bytes);
}

/* The sink was called once with the bytes of the message */
static int delivered(const sink_record *r, uint32_t bytes, unsigned char fill)
{
	return r->calls == 1 && r->bytes == bytes && all_equal(r->data, bytes, fill);
}

static void eager(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'h', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 1, CONTEXT) == 0, "Send");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), 0, 1, CONTEXT, record_sink, &rec, &req) == 0, "IrecvSink");
		CHECK(IBV_Wait(&req, &st) == 0, "it completes");
		CHECK(st.bytes == SMALL && st.msg_bytes == SMALL && st.rankSrc == 0 && st.tag == 1, "the status");
		CHECK(delivered(&rec, SMALL, 'h'), "the data go to the sink, once, and not to the buffer");
	}
}

/* Test, not Wait, finds the completion, and a second Test does not deliver again */
static void polled(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;
	int rc;

	if(me == 0)
	{
		memset(buf, 'i', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 2, CONTEXT) == 0, "Send");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), IBVX_ANY_RANK, 2, CONTEXT, record_sink, &rec, &req) == 0, "IrecvSink from any source");

		while((rc = IBV_Test(&req, &st)) == 0)
			usleep(100);

		CHECK(rc == 1 && IBV_Test(&req, &st) == 1, "Test completes it, and again");
		CHECK(st.rankSrc == 0 && st.bytes == SMALL && delivered(&rec, SMALL, 'i'), "the data go to the sink, once");
		CHECK(IBV_Wait(&req, NULL) == 0, "Wait releases the request");
	}
}

/* The message was there before the receive: the sink is called by IBV_IrecvSink itself */
static void already_arrived(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'j', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 3, CONTEXT) == 0, "Send");
		IBV_Barrier();
	}
	else
	{
		long end = now_ms() + 300;

		/* Polls the network (and takes nothing) until the message is in the pool of buffers */
		while(now_ms() < end)
		{
			IBV_Iprobe(IBVX_ANY_RANK, 99, CONTEXT, NULL);
			usleep(1000);
		}

		IBV_Barrier();
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), 0, 3, CONTEXT, record_sink, &rec, &req) == 0, "IrecvSink");
		CHECK(rec.calls == 1, "the sink has been called when IrecvSink returns");
		CHECK(IBV_Wait(&req, &st) == 0 && delivered(&rec, SMALL, 'j'), "and not again");
	}
}

/* A longer message than the room: the sink gets what fits, and the size sent is in the status */
static void truncated(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'k', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 4, CONTEXT) == 0, "Send");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(40, 0, 4, CONTEXT, record_sink, &rec, &req) == 0 && IBV_Wait(&req, &st) == 0, "IrecvSink with room for 40 bytes");
		CHECK(st.bytes == 40 && st.msg_bytes == SMALL, "the status");
		CHECK(delivered(&rec, 40, 'k'), "the sink gets 40 bytes");
	}
}

/* The data of a message of objects go to the sink, and the number of objects is in the status */
static void objects(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req, sent;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'l', sizeof(buf));
		CHECK(IBV_IsendObjects(buf, sizeof(buf), 5, 1, 5, CONTEXT, &sent) == 0 && IBV_Wait(&sent, NULL) == 0, "IsendObjects");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), 0, 5, CONTEXT, record_sink, &rec, &req) == 0 && IBV_Wait(&req, &st) == 0, "IrecvSink");
		CHECK(st.bytes == SMALL && st.objects == 5, "the status has the number of objects");
		CHECK(delivered(&rec, SMALL, 'l'), "the data go to the sink");
	}
}

/* A synchronous send completes when the receive that takes the message goes through the sink */
static void synchronous(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'm', sizeof(buf));
		CHECK(IBV_Ssend(buf, sizeof(buf), 1, 6, CONTEXT) == 0, "Ssend completes");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), 0, 6, CONTEXT, record_sink, &rec, &req) == 0 && IBV_Wait(&req, &st) == 0, "IrecvSink");
		CHECK(delivered(&rec, SMALL, 'm'), "the data go to the sink");
	}
}

/* Rendezvous: the sender writes the data with RDMA to memory that the library registers for the receive, and the sink gets them when the receive completes */
static void rendezvous(void)
{
	static unsigned char buf[LARGE], got[LARGE];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'n', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 7, CONTEXT) == 0, "Send of a large message");
		CHECK(IBV_Send(buf, sizeof(buf), 1, 8, CONTEXT) == 0, "Send of a large message to a small receive");
		IBV_Barrier();
		CHECK(IBV_Send(buf, sizeof(buf), 1, 18, CONTEXT) == 0, "Send of a large message to a receive that is already posted");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), 0, 7, CONTEXT, record_sink, &rec, &req) == 0 && IBV_Wait(&req, &st) == 0, "IrecvSink");
		CHECK(st.bytes == LARGE && delivered(&rec, LARGE, 'n'), "the data of a rendezvous message go to the sink, once");

		/* The room is below the threshold but the message is not: it is rendezvous, and it is cut */
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(SMALL, 0, 8, CONTEXT, record_sink, &rec, &req) == 0 && IBV_Wait(&req, &st) == 0, "IrecvSink with room for 100 bytes");
		CHECK(st.bytes == SMALL && st.msg_bytes == LARGE && delivered(&rec, SMALL, 'n'), "the sink gets the 100 bytes that fit");

		/* The receive is posted before the start of the rendezvous arrives: the memory is registered when it does, and the sink is not called before the end */
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(LARGE, 0, 18, CONTEXT, record_sink, &rec, &req) == 0 && rec.calls == 0, "IrecvSink posted first");
		IBV_Barrier();
		CHECK(IBV_Wait(&req, &st) == 0 && st.bytes == LARGE && delivered(&rec, LARGE, 'n'), "the sink gets the data, once");
	}
}

/* Two rendezvous of the same source at the same time: the end of each one completes its own receive, whatever the order of the ends and of the waits */
static void two_rendezvous(void)
{
	static unsigned char first[LARGE], second[LARGE];
	static sink_record rec1, rec2;
	ibv_request_t s1, s2, r1, r2;
	ibv_status_t st;

	if(me == 0)
	{
		memset(first, 'x', sizeof(first));
		memset(second, 'y', sizeof(second));
		CHECK(IBV_Isend(first, sizeof(first), 1, 19, CONTEXT, &s1) == 0 && IBV_Isend(second, sizeof(second), 1, 19, CONTEXT, &s2) == 0, "two Isend of large messages");
		CHECK(IBV_Wait(&s2, NULL) == 0 && IBV_Wait(&s1, NULL) == 0, "both complete");
	}
	else
	{
		memset(&rec1, 0, sizeof(rec1));
		memset(&rec2, 0, sizeof(rec2));
		CHECK(IBV_IrecvSink(LARGE, 0, 19, CONTEXT, record_sink, &rec1, &r1) == 0 && IBV_IrecvSink(LARGE, 0, 19, CONTEXT, record_sink, &rec2, &r2) == 0, "two IrecvSink");
		CHECK(IBV_Wait(&r2, &st) == 0 && st.bytes == LARGE, "the second completes first");
		CHECK(IBV_Wait(&r1, &st) == 0 && st.bytes == LARGE, "then the first");
		CHECK(delivered(&rec1, LARGE, 'x') && delivered(&rec2, LARGE, 'y'), "each one gets its own message");
	}
}

/* The requests are reused: a plain receive after one with a sink gets its data in its buffer */
static void plain_after_sink(void)
{
	static unsigned char buf[SMALL], got[SMALL];
	static sink_record rec;
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'p', sizeof(buf));
		CHECK(IBV_Send(buf, sizeof(buf), 1, 11, CONTEXT) == 0 && IBV_Send(buf, sizeof(buf), 1, 12, CONTEXT) == 0, "two sends");
	}
	else
	{
		memset(got, POISON, sizeof(got));
		memset(&rec, 0, sizeof(rec));
		CHECK(IBV_IrecvSink(sizeof(got), 0, 11, CONTEXT, record_sink, &rec, &req) == 0 && IBV_Wait(&req, &st) == 0, "IrecvSink");
		memset(got, POISON, sizeof(got));
		CHECK(IBV_Recv(got, sizeof(got), 0, 12, CONTEXT, &st) == 0, "Recv");
		CHECK(st.bytes == SMALL && rec.calls == 1 && all_equal(got, SMALL, 'p'), "the data of the plain receive are in its buffer");
	}
}

/* A process that sends to itself: the sink gets the data from the buffer of the sender, in whichever order the send and the receive are posted */
static void self(void)
{
	static unsigned char buf[SMALL];
	static sink_record rec;
	ibv_request_t s, r;
	ibv_status_t st;

	if(me != 0)
		return;

	memset(buf, 'o', sizeof(buf));
	memset(&rec, 0, sizeof(rec));
	CHECK(IBV_IrecvSink(SMALL, 0, 9, CONTEXT, record_sink, &rec, &r) == 0 && IBV_Isend(buf, sizeof(buf), 0, 9, CONTEXT, &s) == 0, "IrecvSink and then Isend to itself");
	CHECK(IBV_Wait(&s, NULL) == 0 && IBV_Wait(&r, &st) == 0, "both complete");
	CHECK(st.rankSrc == 0 && st.bytes == SMALL && delivered(&rec, SMALL, 'o'), "the sink gets the data, once");

	memset(buf, 'q', sizeof(buf));
	memset(&rec, 0, sizeof(rec));
	CHECK(IBV_Isend(buf, sizeof(buf), 0, 15, CONTEXT, &s) == 0 && IBV_IrecvSink(SMALL, IBVX_ANY_RANK, 15, CONTEXT, record_sink, &rec, &r) == 0, "Isend to itself and then IrecvSink from any source");
	CHECK(IBV_Wait(&r, &st) == 0 && IBV_Wait(&s, NULL) == 0, "both complete");
	CHECK(st.rankSrc == 0 && st.bytes == SMALL && delivered(&rec, SMALL, 'q'), "the sink gets the data, once");

	/* A message longer than the room is cut */
	memset(&rec, 0, sizeof(rec));
	CHECK(IBV_Isend(buf, sizeof(buf), 0, 16, CONTEXT, &s) == 0 && IBV_IrecvSink(40, 0, 16, CONTEXT, record_sink, &rec, &r) == 0 && IBV_Wait(&r, &st) == 0 && IBV_Wait(&s, NULL) == 0, "a message longer than the receive");
	CHECK(st.bytes == 40 && st.msg_bytes == SMALL && delivered(&rec, 40, 'q'), "the sink gets 40 bytes");

	/* A probe finds the message and takes nothing (it has no sink either), and the receive that follows gets it */
	memset(&rec, 0, sizeof(rec));
	CHECK(IBV_Isend(buf, sizeof(buf), 0, 17, CONTEXT, &s) == 0 && IBV_Iprobe(0, 17, CONTEXT, &st) == 1 && st.bytes == SMALL, "Iprobe finds the message to itself");
	CHECK(rec.calls == 0 && IBV_IrecvSink(SMALL, 0, 17, CONTEXT, record_sink, &rec, &r) == 0 && IBV_Wait(&r, &st) == 0 && IBV_Wait(&s, NULL) == 0, "and the receive after it completes");
	CHECK(delivered(&rec, SMALL, 'q'), "the sink gets the data, once");
}

/* More messages than buffers has the pool: the receive gives its buffer back to the library when it completes, or the sender would wait for ever */
static void many(void)
{
	enum { N = 100 };
	static unsigned char buf[SMALL];
	static sink_record rec;
	unsigned char got[SMALL];
	ibv_request_t req;
	ibv_status_t st;
	int i, ok = 1;

	if(me == 0)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf, 'a' + i % 26, sizeof(buf));

			if(IBV_Send(buf, sizeof(buf), 1, 10, CONTEXT) != 0)
				ok = 0;
		}

		CHECK(ok, "100 sends");
	}
	else
	{
		for(i = 0; i < N; i++)
		{
			memset(got, POISON, sizeof(got));
			memset(&rec, 0, sizeof(rec));

			if(IBV_IrecvSink(sizeof(got), 0, 10, CONTEXT, record_sink, &rec, &req) != 0 || IBV_Wait(&req, &st) != 0
				|| !delivered(&rec, SMALL, 'a' + i % 26))
				ok = 0;
		}

		CHECK(ok, "100 messages go to the sink in order");
	}
}

static void scenarios(void)
{
	eager();
	IBV_Barrier();
	polled();
	IBV_Barrier();
	already_arrived();
	IBV_Barrier();
	truncated();
	IBV_Barrier();
	objects();
	IBV_Barrier();
	synchronous();
	IBV_Barrier();
	rendezvous();
	IBV_Barrier();
	two_rendezvous();
	IBV_Barrier();
	plain_after_sink();
	IBV_Barrier();
	self();
	IBV_Barrier();
	many();
}

int main(void)
{
	return ibvx_two_ranks(scenarios);
}
