/*
 * Tests of the exchange of the connection data over TCP (tcp_exchange.h), with several processes of this machine. They need no RDMA device: the numbers of
 * the QPs are made up.
 */
#include <arpa/inet.h>
#include <netinet/in.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include "tcp_exchange.h"

extern uint16_t rank, nprocs;
extern char **process;
extern int *ports;
extern int ibvx_connect_timeout;
int createSocketTCP(char *server,int port,int passive);

static int failures = 0;

#define CHECK(cond, what) do { if(!(cond)) { fprintf(stderr, "FAILED: %s\n", what); failures++; } else fprintf(stderr, "ok: %s\n", what); } while(0)

#define MAX_RANKS 64

static long now_ms(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return t.tv_sec * 1000L + t.tv_nsec / 1000000L;
}

static int free_port(void)
{
	struct sockaddr_in a;
	socklen_t len = sizeof(a);
	int fd = socket(AF_INET, SOCK_STREAM, 0);

	memset(&a, 0, sizeof(a));
	a.sin_family = AF_INET;
	a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

	if(fd < 0 || bind(fd, (struct sockaddr *)&a, sizeof(a)) != 0 || getsockname(fd, (struct sockaddr *)&a, &len) != 0)
	{
		perror("free_port");
		exit(2);
	}

	close(fd);
	return ntohs(a.sin_port);
}

/* What readMachineFile leaves: all the processes in this machine */
static void job(int n)
{
	int i, port = free_port();

	nprocs = n;
	ports = calloc(n, sizeof(int));
	process = calloc(n, sizeof(char *));

	for(i = 0; i < n; i++)
	{
		ports[i] = port + i;
		process[i] = "127.0.0.1";
	}
}

/* The number of the QP that process a has created for process b */
static uint32_t qpn(int a, int b)
{
	return 0x10000u + (uint32_t)a * 1000u + (uint32_t)b;
}

static IBV_TCP_Conn_Data data_of(int r)
{
	IBV_TCP_Conn_Data d;

	memset(&d, 0, sizeof(d));
	d.rank = r;
	d.lid = 100 + r;
	d.mtu = 1 + r % 5;
	d.gid_index = 7 + r;
	memset(d.gid.raw, 0x20 + r, sizeof(d.gid.raw));
	return d;
}

/* The exchange, as IBV_Init does it: 0 if it says that it went well */
static int exchange(IBV_TCP_Conn_Data *conn)
{
	IBV_TCP_Conn_Data mine = data_of(rank);
	uint32_t qp_nums[MAX_RANKS];
	int i;

	for(i = 0; i < nprocs; i++)
		qp_nums[i] = qpn(rank, i);

	memset(conn, 0, nprocs * sizeof(*conn));
	return TCP_ExchangeData(conn, &mine, qp_nums);
}

static int right_data(const IBV_TCP_Conn_Data *conn)
{
	int i;

	for(i = 0; i < nprocs; i++)
	{
		IBV_TCP_Conn_Data d = data_of(i);

		if(i != rank && (conn[i].rank != i || conn[i].lid != d.lid || conn[i].mtu != d.mtu || conn[i].gid_index != d.gid_index
			|| memcmp(&conn[i].gid, &d.gid, sizeof(d.gid)) != 0 || conn[i].qp_num != qpn(i, rank)))
			return 0;
	}

	return 1;
}

/* Runs body in n processes and returns how many of them exited with 0 */
static int run(int n, int (*body)(void))
{
	pid_t child[MAX_RANKS];
	int i, status, good = 0;

	job(n);

	for(i = 0; i < n; i++)
	{
		if((child[i] = fork()) == 0)
		{
			/* A hang is a failure */
			alarm(20);
			rank = i;
			_exit(body());
		}
	}

	for(i = 0; i < n; i++)
	{
		if(waitpid(child[i], &status, 0) != child[i])
			perror("waitpid");
		else if(WIFEXITED(status) && WEXITSTATUS(status) == 0)
			good++;
		else
			fprintf(stderr, "process %d: %s %d\n", i, WIFEXITED(status) ? "exit code" : "signal", WIFEXITED(status) ? WEXITSTATUS(status) : WTERMSIG(status));
	}

	return good;
}

/* The processes do not start together, and rank 0 is neither the first nor the last one */
static int all_exchange(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS];

	usleep(((rank + 2) % 4) * 20000);

	if(TCP_ExchangeListen() == -1 || exchange(conn) == -1)
		return 1;

	if(!right_data(conn))
		return 2;

	return TCP_ExchangeBarrier() == -1 ? 3 : 0;
}

static long *shared_ms;
static int last_one;

/* One process comes late to the barrier: nobody leaves before it arrives */
static int late_to_barrier(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS];
	long left;

	if(TCP_ExchangeListen() == -1 || exchange(conn) == -1)
		return 1;

	if(rank == last_one)
	{
		usleep(300000);
		*shared_ms = now_ms();
		__sync_synchronize();
	}

	if(TCP_ExchangeBarrier() == -1)
		return 2;

	left = now_ms();
	__sync_synchronize();
	return *shared_ms != 0 && left >= *shared_ms ? 0 : 3;
}

/* After the exchange rank 0 does not listen any more, so that a barrier that needed new connections would wait for ibvx_connect_timeout */
static int barrier_without_connecting(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS];

	ibvx_connect_timeout = 1;

	if(TCP_ExchangeListen() == -1 || exchange(conn) == -1)
		return 1;

	if(rank == 1)
	{
		usleep(100000);

		if(createSocketTCP(process[0], ports[0], 0) != -1)
			return 2;
	}

	return TCP_ExchangeBarrier() == -1 ? 3 : 0;
}

/* The survivors have to know, and soon: they return 0 if the function that was running failed */
static int dies_in_the_exchange(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS], mine = data_of(2);
	long begin = now_ms();
	int fd;

	if(rank == 2)
	{
		/* The others have connected by then: one that comes after rank 0 has failed finds nobody listening, and tries until its time is over */
		usleep(300000);

		if((fd = createSocketTCP(process[0], ports[0], 0)) == -1 || send(fd, &mine, sizeof(mine) / 2, 0) == -1)
			return 1;

		return 0;
	}

	if(TCP_ExchangeListen() == -1)
		return 1;

	if(exchange(conn) != -1)
		return 2;

	/* Rank 0 goes on for a while, so the others only know at once if it closes the connections when it fails, not when it ends */
	if(rank == 0)
	{
		usleep(3000000);
		return 0;
	}

	return now_ms() - begin < 2000 ? 0 : 3;
}

static int dies_before_the_barrier(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS];

	if(TCP_ExchangeListen() == -1 || exchange(conn) == -1)
		return 1;

	if(rank == 2)
		return 0;

	return TCP_ExchangeBarrier() == -1 ? 0 : 2;
}

/* The one that dies is rank 0, in the middle of its answer */
static int root_dies(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS];
	char bytes[4096];
	int l, fd;

	if(rank != 0)
		return exchange(conn) == -1 ? 0 : 2;

	if((l = createSocketTCP(NULL, ports[0], 1)) == -1 || (fd = accept(l, NULL, NULL)) == -1)
		return 1;

	if(recv(fd, bytes, sizeof(IBV_TCP_Conn_Data) + nprocs * sizeof(uint32_t), MSG_WAITALL) <= 0)
		return 1;

	memset(bytes, 0, sizeof(bytes));
	return send(fd, bytes, sizeof(IBV_TCP_Conn_Data) + 10, 0) > 0 ? 0 : 1;
}

static int bad_rank;

/* Rank 1 says that it is another one */
static int wrong_rank(void)
{
	IBV_TCP_Conn_Data conn[MAX_RANKS];
	char bytes[4096];
	IBV_TCP_Conn_Data d = data_of(bad_rank);
	int fd;

	if(rank == 1)
	{
		memset(bytes, 0, sizeof(bytes));
		memcpy(bytes, &d, sizeof(d));

		if((fd = createSocketTCP(process[0], ports[0], 0)) == -1 || send(fd, bytes, sizeof(d) + nprocs * sizeof(uint32_t), 0) == -1)
			return 1;

		/* Until rank 0 closes the connection */
		while(recv(fd, bytes, sizeof(bytes), 0) > 0);
		return 0;
	}

	if(TCP_ExchangeListen() == -1)
		return 1;

	return exchange(conn) == -1 ? 0 : 2;
}

static int late_barrier(int last)
{
	last_one = last;
	*shared_ms = 0;
	return run(4, late_to_barrier);
}

static int from_rank(int r)
{
	bad_rank = r;
	return run(3, wrong_rank);
}

int main(void)
{
	long begin;

	alarm(100);
	/* Seconds: enough for a process that starts late */
	ibvx_connect_timeout = 5;

	if((shared_ms = mmap(NULL, sizeof(long), PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0)) == MAP_FAILED)
	{
		perror("mmap");
		return 2;
	}

	CHECK(run(2, all_exchange) == 2, "2 processes exchange their data");
	CHECK(run(7, all_exchange) == 7, "7 processes that do not start together exchange their data");
	CHECK(run(MAX_RANKS, all_exchange) == MAX_RANKS, "64 processes exchange their data");
	CHECK(late_barrier(0) == 4, "nobody leaves the barrier before rank 0 arrives");
	CHECK(late_barrier(2) == 4, "nobody leaves the barrier before the last process arrives");
	CHECK(run(3, barrier_without_connecting) == 3, "the barrier uses the connections of the exchange");

	begin = now_ms();
	CHECK(run(4, dies_in_the_exchange) == 4, "the exchange fails in all the processes if one dies in the middle of it");
	CHECK(run(4, dies_before_the_barrier) == 4, "the barrier fails in all the processes if one dies before it");
	CHECK(run(2, root_dies) == 2, "the exchange fails if rank 0 dies in the middle of its answer");
	CHECK(from_rank(60000) == 3, "a rank out of range is an error");
	CHECK(from_rank(0) == 3, "a process that says that it is rank 0 is an error");
	CHECK(from_rank(2) == 3, "two processes with the same rank are an error");
	CHECK(now_ms() - begin < 15000, "the failures are seen at once");

	return failures == 0 ? 0 : 1;
}
