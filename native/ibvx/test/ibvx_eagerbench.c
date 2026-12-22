/*
 * Microbenchmarks of the small (eager) messages of ibvx, to compare two builds or two settings on a real network. It is not a test: it checks
 * almost nothing. Run it like ibvx_pingpong (see runIBVX.sh); set IBVX_PRINT_RDMA_DEVICE_INFO=1 to have each process print the inline size that the
 * device gave, the pools of buffers and the registered memory. Every figure is the median of the rounds, in microseconds per operation.
 *
 *   -m latency   half the round trip of Isend+Wait and Irecv+Wait (2 processes)
 *   -m ssync     Issend+Wait with the receiver in Recv: what a synchronous send costs until the receiver has matched it (2 processes)
 *   -m arrived   the receiver finds -B messages already in the pool of buffers: Irecv+Wait for each one, then the same with IBV_TryRecvEager
 *                (2 processes; -B must be smaller than the receive buffers of a peer)
 *   -m any       all the processes but rank 0 send -B messages each, and rank 0 takes them with a receive from any source (3 or more processes)
 *   -s bytes     size of the messages [8]      -N rounds [200]      -B messages per round [16]
 */
#include <getopt.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <ibvx.h>

#define CONTEXT		5
#define TAG		1
#define MARK		2
#define ACK		3

static double now_us(void)
{
	struct timespec ts;

	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1e6 + ts.tv_nsec / 1e3;
}

static int cmp(const void *a, const void *b)
{
	double x = *(const double *)a, y = *(const double *)b;

	return x < y ? -1 : x > y;
}

static double median(double *v, int n)
{
	qsort(v, n, sizeof(double), cmp);
	return v[n / 2];
}

static void must(int rc)
{
	if(rc == -1)
		exit(1);
}

int main(int argc, char **argv)
{
	const char *mode = "latency";
	int size = 8, rounds = 200, batch = 16, c, me, n, i, k;
	double *t1, *t2;
	char *buf, one = 0;

	must(IBV_Init(&argc, argv));

	while((c = getopt(argc, argv, "m:s:N:B:")) != -1)
	{
		if(c == 'm') mode = optarg;
		else if(c == 's') size = atoi(optarg);
		else if(c == 'N') rounds = atoi(optarg);
		else if(c == 'B') batch = atoi(optarg);
	}

	me = IBV_Rank();
	n = IBV_Size();
	buf = calloc(1, size > 1 ? size : 1);
	t1 = calloc(rounds + 20, sizeof(double));
	t2 = calloc(rounds + 20, sizeof(double));

	if(me == 0)
		printf("ibvx_eagerbench mode %s, %d bytes, %d rounds, batch %d, %d processes, %d receive buffers per peer\n", mode, size, rounds, batch, n, IBV_RecvBuffersPerPeer());

	if(strcmp(mode, "latency") == 0 && n == 2)
	{
		for(k = 0; k < rounds * 5 + 200; k++)
		{
			ibv_request_t r;
			double start = now_us();

			if(me == 0)
			{
				must(IBV_Send(buf, size, 1, TAG, CONTEXT));
				must(IBV_Irecv(buf, size, 1, TAG, CONTEXT, &r));
				must(IBV_Wait(&r, NULL));
			}
			else
			{
				must(IBV_Irecv(buf, size, 0, TAG, CONTEXT, &r));
				must(IBV_Wait(&r, NULL));
				must(IBV_Send(buf, size, 0, TAG, CONTEXT));
			}

			if(k >= 200 && k < 200 + rounds + 20)
				t1[k - 200] = (now_us() - start) / 2;
		}

		if(me == 0)
			printf("one-way latency: %.3f us\n", median(t1, rounds));
	}
	else if(strcmp(mode, "ssync") == 0 && n == 2)
	{
		for(k = 0; k < rounds * 5 + 200; k++)
		{
			double start = now_us();

			if(me == 0)
			{
				ibv_request_t r;

				must(IBV_Issend(buf, size, 1, TAG, CONTEXT, &r));
				must(IBV_Wait(&r, NULL));
			}
			else
				must(IBV_Recv(buf, size, 0, TAG, CONTEXT, NULL));

			if(k >= 200 && k < 200 + rounds + 20)
				t1[k - 200] = now_us() - start;
		}

		if(me == 1)
			printf("Issend+Wait: %.3f us\n", median(t1, rounds));
	}
	else if(strcmp(mode, "arrived") == 0 && n == 2)
	{
		for(k = 0; k < 2 * (rounds + 20); k++)
		{
			int fast = k & 1;

			if(me == 0)
			{
				for(i = 0; i < batch; i++)
					must(IBV_Send(buf, size, 1, TAG, CONTEXT));

				must(IBV_Send(&one, 1, 1, MARK, CONTEXT));
				must(IBV_Recv(&one, 1, 1, ACK, CONTEXT, NULL));
			}
			else
			{
				double start;

				must(IBV_Recv(&one, 1, 0, MARK, CONTEXT, NULL));
				start = now_us();

				for(i = 0; i < batch; i++)
				{
					ibv_request_t r;

					if(fast && IBV_TryRecvEager(buf, size, 0, TAG, CONTEXT, NULL, NULL, NULL) == 1)
						continue;

					must(IBV_Irecv(buf, size, 0, TAG, CONTEXT, &r));
					must(IBV_Wait(&r, NULL));
				}

				(fast ? t2 : t1)[k / 2] = (now_us() - start) / batch;
				must(IBV_Send(&one, 1, 0, ACK, CONTEXT));
			}
		}

		if(me == 1)
			printf("already arrived: Irecv+Wait %.3f us, TryRecvEager %.3f us\n", median(t1, rounds + 20), median(t2, rounds + 20));
	}
	else if(strcmp(mode, "any") == 0 && n >= 3)
	{
		for(k = 0; k < rounds + 20; k++)
		{
			if(me == 0)
			{
				double start;

				for(i = 1; i < n; i++)
					must(IBV_Recv(&one, 1, i, MARK, CONTEXT, NULL));

				start = now_us();

				for(i = 0; i < batch * (n - 1); i++)
				{
					ibv_request_t r;

					must(IBV_Irecv(buf, size, IBVX_ANY_RANK, TAG, CONTEXT, &r));
					must(IBV_Wait(&r, NULL));
				}

				t1[k] = (now_us() - start) / (batch * (n - 1));

				for(i = 1; i < n; i++)
					must(IBV_Send(&one, 1, i, ACK, CONTEXT));
			}
			else
			{
				for(i = 0; i < batch; i++)
					must(IBV_Send(buf, size, 0, TAG, CONTEXT));

				must(IBV_Send(&one, 1, 0, MARK, CONTEXT));
				must(IBV_Recv(&one, 1, 0, ACK, CONTEXT, NULL));
			}
		}

		if(me == 0)
			printf("receive from any source of %d senders: %.3f us per message\n", n - 1, median(t1, rounds + 20));
	}
	else if(me == 0)
		fprintf(stderr, "unknown mode %s or a wrong number of processes (%d)\n", mode, n);

	IBV_Barrier();
	must(IBV_Finalize());
	return 0;
}
