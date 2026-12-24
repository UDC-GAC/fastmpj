/*
 * Large messages between two processes (see ibvx_two_ranks.h) in more memory than may be registered at the same time. The cache of registered memory gives back
 * what no operation uses, the least recently used first: when it reaches its own limit (IBVX_RCACHE_LIMIT) and when the system refuses to register more
 * (RLIMIT_MEMLOCK). Nothing is left registered at the end. The registrations are counted by the functions of verbs that this program puts in the way.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <sys/resource.h>
#include "ibvx_two_ranks.h"

#define LARGE		(1u << 20)
#define MESSAGES	40
#define CONTEXT		11

static long registered = 0, most = 0;	/* Bytes */
static int regions = 0, refused = 0;

#undef ibv_reg_mr
struct ibv_mr *ibv_reg_mr(struct ibv_pd *pd, void *addr, size_t length, int access)
{
	static struct ibv_mr *(*real)(struct ibv_pd *, void *, size_t, int);
	struct ibv_mr *mr;

	if(real == NULL)
		*(void **)&real = dlvsym(RTLD_NEXT, "ibv_reg_mr", "IBVERBS_1.1");

	if((mr = real(pd, addr, length, access)) == NULL)
	{
		refused++;
		return NULL;
	}

	regions++;
	registered += length;
	most = registered > most ? registered : most;
	return mr;
}

int ibv_dereg_mr(struct ibv_mr *mr)
{
	static int (*real)(struct ibv_mr *);
	long length = mr->length;

	if(real == NULL)
		*(void **)&real = dlvsym(RTLD_NEXT, "ibv_dereg_mr", "IBVERBS_1.1");

	regions--;
	registered -= length;
	return real(mr);
}

/* Each message in memory of its own, that stays allocated: all of it would be registered at the end */
static void messages(void)
{
	unsigned char *buf[MESSAGES];
	ibv_status_t st;
	int i, wrong = 0;

	for(i = 0; i < MESSAGES; i++)
	{
		if((buf[i] = malloc(LARGE)) == NULL)
			exit(2);

		memset(buf[i], me == 0 ? 1 + i : 0, LARGE);

		if((me == 0 ? IBV_Send(buf[i], LARGE, 1, 1, CONTEXT) : IBV_Recv(buf[i], LARGE, 0, 1, CONTEXT, &st)) == -1)
		{
			CHECK(0, "a message");
			exit(1);
		}

		wrong += !all_equal(buf[i], LARGE, 1 + i);
	}

	CHECK(wrong == 0, "all the messages have their data");

	for(i = 0; i < MESSAGES; i++)
		free(buf[i]);
}

static void limit_of_the_cache(void)
{
	long before = registered;

	messages();
	CHECK(most - before <= 8l * LARGE, "never more than the 8 MiB of the limit");
	CHECK(most - before >= 7l * LARGE, "but the cache uses them");
	CHECK(refused == 0, "the system did not refuse any");
}

static void limit_of_the_system(void)
{
	struct rlimit limit;

	getrlimit(RLIMIT_MEMLOCK, &limit);
	limit.rlim_cur = 8u << 20;

	if(limit.rlim_max != RLIM_INFINITY && limit.rlim_max < limit.rlim_cur)
		limit.rlim_cur = limit.rlim_max;

	CHECK(setrlimit(RLIMIT_MEMLOCK, &limit) == 0, "setrlimit");
	messages();
	CHECK(refused > 0, "the system refused some");
}

static void nothing_left(void)
{
	CHECK(regions == 0 && registered == 0, "nothing is registered at the end");
}

int main(int argc, char **argv)
{
	after_finalize = nothing_left;

	if(geteuid() == 0 && argc > 1)
	{
		fprintf(stderr, "The limit of the system does not apply to root: the test is skipped\n");
		return 77;
	}

	return ibvx_two_ranks(argc > 1 ? limit_of_the_system : limit_of_the_cache);
}
