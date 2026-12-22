/* Tests of the synchronous sends of ibvx between two processes (see ibvx_two_ranks.h) */
#include "ibvx_two_ranks.h"

#define SMALL		100
#define LARGE		20000
#define CONTEXT		7
#define TAG_IDLE	99

/* The receiver polls the network without taking any message, so that whatever the library does on arrival has happened */
static void idle(long ms)
{
	long end = now_ms() + ms;

	while(now_ms() < end)
	{
		IBV_Iprobe(IBVX_ANY_RANK, TAG_IDLE, CONTEXT, NULL);
		usleep(1000);
	}
}

/* A small synchronous send does not use the memory of the program after the call has returned */
static void send_buffer_is_free(void)
{
	unsigned char buf[SMALL], got[SMALL];
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'A', sizeof(buf));
		CHECK(IBV_Issend(buf, sizeof(buf), 1, 1, CONTEXT, &req) == 0, "Issend of a small message");
		memset(buf, 'Z', sizeof(buf));
		IBV_Barrier();
		CHECK(IBV_Wait(&req, &st) == 0, "the Issend completes");
	}
	else
	{
		IBV_Barrier();
		memset(got, 0, sizeof(got));
		CHECK(IBV_Recv(got, sizeof(got), 0, 1, CONTEXT, &st) == 0, "Recv");
		CHECK(st.bytes == SMALL && all_equal(got, SMALL, 'A'), "the data are those of the moment of the call");
	}
}

/* A synchronous send is not complete until the receive has been posted, however long the receiver has had the message */
static void not_complete_before_the_receive(void)
{
	unsigned char buf[SMALL], got[SMALL];
	ibv_request_t req;
	ibv_status_t st;
	int early = 0;

	if(me == 0)
	{
		long end;

		memset(buf, 'B', sizeof(buf));
		CHECK(IBV_Issend(buf, sizeof(buf), 1, 2, CONTEXT, &req) == 0, "Issend of a small message");
		end = now_ms() + 300;

		while(now_ms() < end)
		{
			if(IBV_Test(&req, NULL) == 1)
			{
				early = 1;
				break;
			}

			usleep(1000);
		}

		CHECK(!early, "it is not complete while nobody has received the message");
		CHECK(IBV_Wait(&req, &st) == 0, "it completes once the message is received");
	}
	else
	{
		idle(500);
		memset(got, 0, sizeof(got));
		CHECK(IBV_Recv(got, sizeof(got), 0, 2, CONTEXT, &st) == 0, "Recv");
		CHECK(st.bytes == SMALL && all_equal(got, SMALL, 'B'), "the data arrive");
	}
}

/* A message longer than the receive is cut, and the sender completes all the same */
static void truncated(void)
{
	unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'C', sizeof(buf));
		CHECK(IBV_Ssend(buf, sizeof(buf), 1, 3, CONTEXT) == 0, "Ssend completes although the receive is shorter");
	}
	else
	{
		memset(got, 0, sizeof(got));
		CHECK(IBV_Recv(got, 40, 0, 3, CONTEXT, &st) == 0, "Recv with room for 40 bytes");
		CHECK(st.bytes == 40 && st.msg_bytes == SMALL && all_equal(got, 40, 'C') && all_equal(got + 40, 60, 0), "what fits is stored, no more, and the size sent is known");
	}
}

/* A receive from any source tells the sender of a synchronous send that it was received */
static void any_source(void)
{
	unsigned char buf[SMALL], got[SMALL];
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'D', sizeof(buf));
		CHECK(IBV_Ssend(buf, sizeof(buf), 1, 4, CONTEXT) == 0, "Ssend to a receive from any source");
	}
	else
	{
		memset(got, 0, sizeof(got));
		CHECK(IBV_Recv(got, sizeof(got), IBVX_ANY_RANK, IBVX_ANY_TAG, CONTEXT, &st) == 0, "Recv from any source and with any tag");
		CHECK(st.rankSrc == 0 && st.tag == 4 && st.bytes == SMALL && all_equal(got, SMALL, 'D'), "the source, the tag and the data");
	}
}

/* The number of objects of a synchronous message is known by a probe and by the receive */
static void objects(void)
{
	unsigned char buf[SMALL], got[SMALL];
	ibv_request_t req;
	ibv_status_t st;

	if(me == 0)
	{
		memset(buf, 'E', sizeof(buf));
		CHECK(IBV_IssendObjects(buf, sizeof(buf), 7, 1, 5, CONTEXT, &req) == 0, "IssendObjects");
		CHECK(IBV_Wait(&req, &st) == 0, "it completes");
	}
	else
	{
		memset(&st, 0, sizeof(st));
		CHECK(IBV_Probe(0, 5, CONTEXT, &st) == 1, "Probe");
		CHECK(st.bytes == SMALL && st.objects == 7, "the probe gives the size and the number of objects");
		memset(got, 0, sizeof(got));
		CHECK(IBV_Recv(got, sizeof(got), 0, 5, CONTEXT, &st) == 0, "Recv");
		CHECK(st.bytes == SMALL && st.objects == 7 && all_equal(got, SMALL, 'E'), "the receive gives the data and the number of objects");
	}
}

/* Small and large messages of the same source, tag and context, synchronous or not, are received in the order they were sent */
static void order(void)
{
	static unsigned char a[SMALL], b[SMALL], c[LARGE], d[SMALL];
	static unsigned char got[LARGE];
	ibv_request_t r[4];
	ibv_status_t st;
	int i;

	if(me == 0)
	{
		memset(a, 'a', sizeof(a));
		memset(b, 'b', sizeof(b));
		memset(c, 'c', sizeof(c));
		memset(d, 'd', sizeof(d));
		CHECK(IBV_Issend(a, sizeof(a), 1, 6, CONTEXT, &r[0]) == 0 && IBV_Isend(b, sizeof(b), 1, 6, CONTEXT, &r[1]) == 0
			&& IBV_Isend(c, sizeof(c), 1, 6, CONTEXT, &r[2]) == 0 && IBV_Issend(d, sizeof(d), 1, 6, CONTEXT, &r[3]) == 0, "four sends of the same tag");

		for(i = 0; i < 4; i++)
			CHECK(IBV_Wait(&r[i], NULL) == 0, "the send completes");
	}
	else
	{
		static const unsigned char expect[4] = { 'a', 'b', 'c', 'd' };
		static const uint32_t size[4] = { SMALL, SMALL, LARGE, SMALL };

		for(i = 0; i < 4; i++)
		{
			memset(got, 0, sizeof(got));
			CHECK(IBV_Recv(got, sizeof(got), 0, 6, CONTEXT, &st) == 0, "Recv");
			CHECK(st.bytes == size[i] && all_equal(got, size[i], expect[i]), "the messages arrive in the order of the sends");
		}
	}
}

/* No data at all */
static void empty(void)
{
	unsigned char got[8];
	ibv_status_t st;

	if(me == 0)
		CHECK(IBV_Ssend(got, 0, 1, 7, CONTEXT) == 0, "Ssend of no bytes");
	else
	{
		CHECK(IBV_Recv(got, sizeof(got), 0, 7, CONTEXT, &st) == 0, "Recv");
		CHECK(st.bytes == 0, "no bytes arrive");
	}
}

/* More synchronous sends in flight than buffers has the pool of the library: the receiver goes on answering */
static void many(void)
{
	enum { N = 100 };
	static unsigned char buf[N][SMALL];
	unsigned char got[SMALL];
	ibv_request_t r[N];
	ibv_status_t st;
	int i, ok = 1;

	if(me == 0)
	{
		for(i = 0; i < N; i++)
		{
			memset(buf[i], 'a' + i % 26, SMALL);

			if(IBV_Issend(buf[i], SMALL, 1, 8, CONTEXT, &r[i]) != 0)
				ok = 0;
		}

		for(i = 0; i < N; i++)
			if(IBV_Wait(&r[i], NULL) != 0)
				ok = 0;

		CHECK(ok, "100 Issend in flight complete");
	}
	else
	{
		for(i = 0; i < N; i++)
		{
			memset(got, 0, sizeof(got));

			if(IBV_Recv(got, sizeof(got), 0, 8, CONTEXT, &st) != 0 || st.bytes != SMALL || !all_equal(got, SMALL, 'a' + i % 26))
				ok = 0;
		}

		CHECK(ok, "100 messages arrive in order");
	}
}

/*
 * Around the largest size that goes eager: the message of an eager synchronous send has the id of the request (4 bytes) and, with objects, their number
 * (4 bytes) besides the data, and it has to fit in the buffers of the receiver. The threshold of this test is 4096.
 */
static void threshold(void)
{
	static const uint32_t plain[] = { 4091, 4092, 4093, 4096, 4097 };
	static const uint32_t with_objects[] = { 4087, 4088, 4089, 4096 };
	static unsigned char buf[4200], got[4200];
	ibv_request_t req;
	ibv_status_t st;
	size_t i;

	for(i = 0; i < sizeof(plain) / sizeof(plain[0]) + sizeof(with_objects) / sizeof(with_objects[0]); i++)
	{
		int objs = i >= sizeof(plain) / sizeof(plain[0]);
		uint32_t size = objs ? with_objects[i - sizeof(plain) / sizeof(plain[0])] : plain[i];
		int ok;

		if(me == 0)
		{
			memset(buf, 'g' + (int)i, size);
			ok = (objs ? IBV_IssendObjects(buf, size, 3, 1, 10, CONTEXT, &req) : IBV_Issend(buf, size, 1, 10, CONTEXT, &req)) == 0 && IBV_Wait(&req, NULL) == 0;
			CHECK(ok, "a synchronous send of a size near the threshold completes");
		}
		else
		{
			memset(got, 0, sizeof(got));
			ok = IBV_Recv(got, sizeof(got), 0, 10, CONTEXT, &st) == 0 && st.bytes == size && st.objects == (objs ? 3u : 0u) && all_equal(got, size, 'g' + (int)i);
			CHECK(ok, "and arrives whole");
		}
	}
}

/* A process that sends synchronously to itself */
static void self(void)
{
	unsigned char buf[SMALL], got[SMALL];
	ibv_request_t s, r;
	ibv_status_t st;

	if(me != 0)
		return;

	memset(buf, 'F', sizeof(buf));
	memset(got, 0, sizeof(got));
	CHECK(IBV_Irecv(got, sizeof(got), 0, 9, CONTEXT, &r) == 0 && IBV_Issend(buf, sizeof(buf), 0, 9, CONTEXT, &s) == 0, "Irecv and Issend to itself");
	CHECK(IBV_Wait(&s, NULL) == 0 && IBV_Wait(&r, &st) == 0, "both complete");
	CHECK(st.bytes == SMALL && all_equal(got, SMALL, 'F'), "the data arrive");
}

static void scenarios(void)
{
	send_buffer_is_free();
	IBV_Barrier();
	not_complete_before_the_receive();
	IBV_Barrier();
	truncated();
	IBV_Barrier();
	any_source();
	IBV_Barrier();
	objects();
	IBV_Barrier();
	order();
	IBV_Barrier();
	empty();
	IBV_Barrier();
	many();
	IBV_Barrier();
	threshold();
	IBV_Barrier();
	self();
}

int main(void)
{
	return ibvx_two_ranks(scenarios);
}
