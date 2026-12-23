/*
 * Rank 0 listens before it opens the RDMA device, which is the first of the slow steps of IBV_Init: the other processes find it there and do not have to
 * wait and try again. The function of the library that opens the device is replaced by one of this program, that looks at the port and fails, so no RDMA
 * device is needed.
 * IBV_Init fails then, and rank 0 must not go on listening.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include "ibvx.h"

int createSocketTCP(char *server,int port,int passive);
extern int ibvx_connect_timeout;

static int calls = 0, listening = 0;

struct ibv_context* OpenRDMADevice(char *name,int port)
{
	int fd;

	(void)name;
	(void)port;
	calls++;
	ibvx_connect_timeout = 1;

	if((fd = createSocketTCP("127.0.0.1", atoi(getenv("IBVX_INIT_PORT")), 0)) != -1)
	{
		listening = 1;
		close(fd);
	}

	return NULL;
}

int main(void)
{
	char machines[] = "/tmp/ibvx_listen.XXXXXX", port[16];
	char *argv[] = {"ibvx_listen_test", "0", "2", machines, NULL};
	int argc = 4, fd, result, still;

	alarm(20);

	if((fd = mkstemp(machines)) == -1 || write(fd, "127.0.0.1\n127.0.0.1\n", 20) != 20)
	{
		perror("machines file");
		return 2;
	}

	close(fd);
	snprintf(port, sizeof(port), "%d", 20000 + (int)(getpid() % 10000));
	setenv("IBVX_INIT_PORT", port, 1);
	setenv("IBVX_INIT", "TCP", 1);
	result = IBV_Init(&argc, argv);
	unlink(machines);
	still = createSocketTCP("127.0.0.1", atoi(port), 0) != -1;

	if(calls != 1 || result != -1)
	{
		fprintf(stderr, "FAILED: IBV_Init has to call the function of this program once and fail (%d calls, result %d)\n", calls, result);
		return 1;
	}

	fprintf(stderr, "%s: rank 0 listens before it opens the device\n", listening ? "ok" : "FAILED");
	fprintf(stderr, "%s: it does not after IBV_Init has failed, so the others do not wait for its answer\n", still ? "FAILED" : "ok");
	return listening && !still ? 0 : 1;
}
