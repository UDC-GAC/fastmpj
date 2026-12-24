/*
 * Harness of the tests of ibvx with two processes of this machine. They need an RDMA device (a real one or soft-RoCE, rdma_rxe), and are skipped
 * (exit code 77) if there is none.
 *
 * (A setting that is already in the environment is not changed, so that a test can run with others.)
 * The pools and the rendezvous threshold are as small as ibvx accepts, so that the registered memory stays far below the limit of an
 * unprivileged user: a message of up to 4096 bytes goes eager and a longer one goes with rendezvous.
 *
 * A test includes this file and has a main() that returns ibvx_two_ranks(body): body() runs in each of the two processes once IBV_Init has returned,
 * and uses CHECK and IBV_Barrier.
 */
#ifndef IBVX_TWO_RANKS_H
#define IBVX_TWO_RANKS_H

#include <infiniband/verbs.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include "ibvx.h"

static int failures = 0;
static int me;

/* What a test checks once IBV_Finalize has returned */
static void (*after_finalize)(void) = NULL;

#define CHECK(cond, what) do { if(!(cond)) { fprintf(stderr, "rank %d FAILED: %s\n", me, what); failures++; } else fprintf(stderr, "rank %d ok: %s\n", me, what); } while(0)

static __attribute__((unused)) long now_ms(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return t.tv_sec * 1000L + t.tv_nsec / 1000000L;
}

static __attribute__((unused)) int all_equal(const unsigned char *p, size_t n, unsigned char c)
{
	size_t i;

	for(i = 0; i < n; i++)
		if(p[i] != c)
			return 0;

	return 1;
}

static int run_rank(int rank, int nranks, const char *machines, void (*body)(void))
{
	char a1[16], a2[16];
	char *argv[5];
	int argc = 4;

	me = rank;
	alarm(100);
	snprintf(a1, sizeof(a1), "%d", rank);
	snprintf(a2, sizeof(a2), "%d", nranks);
	argv[0] = "ibvx_test";
	argv[1] = a1;
	argv[2] = a2;
	argv[3] = (char *)machines;
	argv[4] = NULL;

	if(IBV_Init(&argc, argv) == -1)
	{
		fprintf(stderr, "rank %d FAILED: IBV_Init\n", rank);
		return 1;
	}

	body();
	IBV_Barrier();

	if(IBV_Finalize() == -1)
		failures++;

	if(after_finalize != NULL)
		after_finalize();

	return failures == 0 ? 0 : 1;
}

/*
 * A device that is listed is not enough. The runners of GitHub have virtual functions of Azure (ConnectX-5 and MANA) that verbs lists and opens,
 * but that fail at the first ibv_create_cq or have no GID, so IBV_Init stops. This does what IBV_Init does with the first device (it uses it
 * unless one is named) up to the first things it needs: a queue, an active port and the GID at the default port and index.
 */
static int has_rdma_device(void)
{
	struct ibv_device **list;
	struct ibv_context *context;
	struct ibv_cq *cq;
	struct ibv_port_attr port;
	union ibv_gid gid;
	int num = 0, usable = 0;

	if((list = ibv_get_device_list(&num)) == NULL)
		return 0;

	if(num > 0 && (context = ibv_open_device(list[0])) != NULL)
	{
		if((cq = ibv_create_cq(context, 16, NULL, NULL, 0)) != NULL)
		{
			usable = ibv_query_port(context, 1, &port) == 0 && port.state == IBV_PORT_ACTIVE && ibv_query_gid(context, 1, 0, &gid) == 0;
			ibv_destroy_cq(cq);
		}

		ibv_close_device(context);
	}

	ibv_free_device_list(list);
	return usable;
}

static int ibvx_ranks(int nranks, void (*body)(void))
{
	char dir[] = "/tmp/ibvx_test.XXXXXX";
	char machines[sizeof(dir) + 16];
	char host[256], port[16];
	pid_t child[16];
	FILE *f;
	int i, status, rc = 0;

	if(!has_rdma_device())
	{
		fprintf(stderr, "No RDMA device: the test is skipped\n");
		return 77;
	}

	if(mkdtemp(dir) == NULL)
	{
		perror("mkdtemp");
		return 2;
	}

	snprintf(machines, sizeof(machines), "%s/machines", dir);
	gethostname(host, sizeof(host));

	if((f = fopen(machines, "w")) == NULL)
	{
		perror("fopen");
		return 2;
	}

	for(i = 0; i < nranks; i++)
		fprintf(f, "%s\n", host);

	fclose(f);

	/* One port per run, below 32768 (the ephemeral ports begin there) */
	snprintf(port, sizeof(port), "%d", 20000 + (int)(getpid() % 10000));
	setenv("IBVX_INIT_PORT", port, 1);
	setenv("IBVX_RNDV_THRESHOLD", "4096", 0);
	setenv("IBVX_BUFFERS_SEND", "16", 0);
	setenv("IBVX_BUFFERS_RECV", "8", 0);

	for(i = 0; i < nranks; i++)
	{
		if((child[i] = fork()) == 0)
			_exit(run_rank(i, nranks, machines, body));

		if(child[i] < 0)
		{
			perror("fork");
			rc = 2;
		}
	}

	for(i = 0; i < nranks; i++)
	{
		if(child[i] > 0 && waitpid(child[i], &status, 0) > 0 && !(WIFEXITED(status) && WEXITSTATUS(status) == 0))
			rc = 1;
	}

	/* The directory only has the machine file */
	unlink(machines);
	rmdir(dir);
	return rc;
}

#define ibvx_two_ranks(body) ibvx_ranks(2, body)

#endif /* IBVX_TWO_RANKS_H */
