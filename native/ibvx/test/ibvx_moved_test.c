/*
 * Large messages between two processes (see ibvx_two_ranks.h) while the owner of the memory says that it may have moved: the operations that are under
 * way end well, and what was registered before is released and registered again.
 */
#include <sys/mman.h>
#include "ibvx_two_ranks.h"
#include "IBVBufferCache.h"

#define LARGE		65536
#define CONTEXT		9

extern IBVBufferCache RDMACache;

static unsigned char *map(void *where)
{
	unsigned char *p = mmap(where, LARGE, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | (where != NULL ? MAP_FIXED : 0), -1, 0);

	if(p == MAP_FAILED)
	{
		perror("mmap");
		exit(2);
	}

	return p;
}

/* The same address with other memory behind, as the heap of Java when it shrinks and grows */
static void other_memory_at_the_same_address(void)
{
	unsigned char *buf = map(NULL);
	ibv_status_t st;
	int i;

	for(i = 0; i < 4; i++)
	{
		if(me == 0)
		{
			memset(buf, 'a' + i, LARGE);
			CHECK(IBV_Send(buf, LARGE, 1, 1, CONTEXT) == 0, "Send");
		}
		else
		{
			memset(buf, 0, LARGE);
			CHECK(IBV_Recv(buf, LARGE, 0, 1, CONTEXT, &st) == 0, "Recv");
			CHECK(all_equal(buf, LARGE, 'a' + i), "the data are those of this message");
		}

		IBV_Barrier();
		map(buf);
		IBV_MemoryMayHaveMoved();
	}

	CHECK(RDMACache.tamano <= 1, "the old registrations do not stay");
	munmap(buf, LARGE);
}

/* The notice comes while the messages are under way */
static void in_the_middle(void)
{
	static unsigned char buf[4][LARGE];
	ibv_request_t req[4];
	ibv_status_t st;
	int i;

	for(i = 0; i < 4; i++)
	{
		memset(buf[i], me == 0 ? 'k' + i : 0, LARGE);
		CHECK((me == 0 ? IBV_Isend(buf[i], LARGE, 1, 2, CONTEXT, &req[i]) : IBV_Irecv(buf[i], LARGE, 0, 2, CONTEXT, &req[i])) == 0, "start");
		IBV_MemoryMayHaveMoved();
	}

	for(i = 0; i < 4; i++)
	{
		CHECK(IBV_Wait(&req[i], &st) == 0, "it ends");
		IBV_MemoryMayHaveMoved();
		CHECK(me == 0 || all_equal(buf[i], LARGE, 'k' + i), "with its data");
	}
}

static void body(void)
{
	other_memory_at_the_same_address();
	in_the_middle();
}

int main(void)
{
	return ibvx_two_ranks(body);
}
