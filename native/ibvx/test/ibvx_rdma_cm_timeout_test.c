/*
 * IBV_Init with RDMA_CM does not wait for ever for a process that does not connect: it fails after IBVX_CONNECT_TIMEOUT seconds and says which one is missing.
 * The functions of librdmacm are replaced by those of this program, which make up the events, so no RDMA device is needed. No connection is completed here,
 * because that needs a device.
 */
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <rdma/rdma_cma.h>
#include "ibvx_priv.h"

#define PORT 20000		/* Only a number: nobody listens on it */
#define TRANSIENT_ERRORS 3
#define MAX_EVENTS 16
#define DID_NOT_END 3

extern IBV_RDMA_CM_Conn_Data *connectionData;

/* What the process with a lower rank does when this one tries to connect */
typedef enum { SILENT, ROUTE_ERROR, NOT_LISTENING, TRANSIENT_ROUTE_ERROR, DISCARDED_EVENT } behaviour;

typedef struct
{
	const char *name;
	char *rank, *nprocs;
	behaviour lower[2];		/* Of ranks 0 and 1 */
	const char *expected[2];	/* What the messages have to say */
	int timeout;			/* It has to end because of IBVX_CONNECT_TIMEOUT */
} test_case;

static const test_case CASES[] =
{
	{"the route always fails", "1", "2", {ROUTE_ERROR}, {"rank 0 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT), last error: RDMA_CM_EVENT_ROUTE_ERROR (status -110)"}, 1},
	{"the other process never listens", "1", "2", {NOT_LISTENING}, {"rank 0 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT), last error: RDMA_CM_EVENT_REJECTED (status 8)"}, 1},
	{"a higher rank never connects", "0", "2", {SILENT}, {"rank 1 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT)\n"}, 1},
	{"librdmacm discards an event and there are no more", "1", "2", {DISCARDED_EVENT}, {"rank 0 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT)\n"}, 1},
	{"two processes are missing", "2", "3", {ROUTE_ERROR, SILENT}, {"rank 0 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT), last error: RDMA_CM_EVENT_ROUTE_ERROR", "rank 1 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT)\n"}, 1},
	{"many processes are missing", "0", "12", {SILENT}, {"rank 8 (127.0.0.1) did not connect in 1 seconds (IBVX_CONNECT_TIMEOUT)\n", "IBV_Init_RDMA_CM(): Error: and 3 more processes\n"}, 1},
	{"the route fails only at first", "1", "2", {TRANSIENT_ROUTE_ERROR}, {"CONNECTING to rank 0 after 3 errors"}, 0},
};

#define NCASES ((int)(sizeof(CASES) / sizeof(CASES[0])))

static const test_case *current;
static long routes = 0;

/* The events that are waiting. There is a byte in the pipe for each one, so that the descriptor of the channel can be polled as the real one */
static struct rdma_event_channel channel;
static int pipe_fd[2];
static struct { struct rdma_cm_id *id; enum rdma_cm_event_type type; int status, discard; } events[MAX_EVENTS];
static int first = 0, last = 0;

static void put_event(struct rdma_cm_id *id, enum rdma_cm_event_type type, int status, int discard)
{
	events[last % MAX_EVENTS].id = id;
	events[last % MAX_EVENTS].type = type;
	events[last % MAX_EVENTS].status = status;
	events[last % MAX_EVENTS].discard = discard;
	last++;

	if(write(pipe_fd[1], "e", 1) != 1)
		_exit(9);
}

struct rdma_event_channel *rdma_create_event_channel(void)
{
	if(pipe(pipe_fd) != 0)
		return NULL;

	channel.fd = pipe_fd[0];
	return &channel;
}

int rdma_create_id(struct rdma_event_channel *c, struct rdma_cm_id **id, void *data, enum rdma_port_space ps)
{
	(void)c; (void)data; (void)ps;
	return (*id = calloc(1, sizeof(**id))) == NULL ? -1 : 0;
}

int rdma_bind_addr(struct rdma_cm_id *id, struct sockaddr *addr) { (void)id; (void)addr; return 0; }
int rdma_listen(struct rdma_cm_id *id, int backlog) { (void)id; (void)backlog; return 0; }
int rdma_destroy_id(struct rdma_cm_id *id) { free(id); return 0; }

int rdma_ack_cm_event(struct rdma_cm_event *event) { free(event); return 0; }

int rdma_resolve_addr(struct rdma_cm_id *id, struct sockaddr *src, struct sockaddr *dst, int ms)
{
	int dest = ntohs(((struct sockaddr_in *)dst)->sin_port) - PORT;

	(void)src; (void)ms;

	/* What the library does when the address is resolved, which needs a device */
	connectionData[dest].rank = dest;
	id->context = &connectionData[dest];

	switch(current->lower[dest])
	{
		case ROUTE_ERROR:
		case TRANSIENT_ROUTE_ERROR: put_event(id, RDMA_CM_EVENT_ROUTE_ERROR, -ETIMEDOUT, 0); break;
		case NOT_LISTENING: put_event(id, RDMA_CM_EVENT_REJECTED, 8, 0); break;
		case DISCARDED_EVENT: put_event(id, RDMA_CM_EVENT_ROUTE_ERROR, 0, 1); break;
		case SILENT: break;
	}

	return 0;
}

int rdma_resolve_route(struct rdma_cm_id *id, int ms)
{
	int dest = ((IBV_RDMA_CM_Conn_Data *)id->context)->rank;

	(void)ms;
	routes++;

	if(current->lower[dest] == TRANSIENT_ROUTE_ERROR && routes == TRANSIENT_ERRORS)
		put_event(id, RDMA_CM_EVENT_ROUTE_RESOLVED, 0, 0);
	else
		put_event(id, RDMA_CM_EVENT_ROUTE_ERROR, -ETIMEDOUT, 0);

	return 0;
}

/* As the real one, it blocks if the descriptor does, and it may discard an event and look for the next one */
int rdma_get_cm_event(struct rdma_event_channel *c, struct rdma_cm_event **event)
{
	char byte;
	int e;

	do
	{
		if(read(c->fd, &byte, 1) != 1)
			return -1;

		e = first++ % MAX_EVENTS;
	}
	while(events[e].discard);

	if((*event = calloc(1, sizeof(**event))) == NULL)
		return -1;

	(*event)->id = events[e].id;
	(*event)->event = events[e].type;
	(*event)->status = events[e].status;
	return 0;
}

/* A function of the library: the connection needs a device, so it ends here */
int RDMA_CM_Connect(struct rdma_cm_id *socket, uint16_t peer_rank)
{
	(void)socket;
	fprintf(stderr, "CONNECTING to rank %u after %ld errors\n", peer_rank, routes);
	return -1;
}

static double now(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return t.tv_sec + t.tv_nsec / 1e9;
}

static const char *machines_file;

static void did_not_end(int s)
{
	(void)s;
	unlink(machines_file);
	_exit(DID_NOT_END);
}

static int run_case(const test_case *c)
{
	char machines[] = "/tmp/ibvx_rdma_cm.XXXXXX";
	char *argv[] = {"ibvx_rdma_cm_timeout_test", c->rank, c->nprocs, machines, NULL};
	int argc = 4, result, bad = 0, i, fd;
	char text[8192];
	FILE *messages = tmpfile();
	double start;
	size_t n;

	if((fd = mkstemp(machines)) == -1)
		return 2;

	for(i = 0; i < atoi(c->nprocs); i++)
		if(write(fd, "127.0.0.1\n", 10) != 10)
			return 2;

	close(fd);
	current = c;
	signal(SIGALRM, did_not_end);
	machines_file = machines;
	alarm(6);	/* A wait without a limit */

	if(messages == NULL || dup2(fileno(messages), STDERR_FILENO) == -1)
		return 2;

	start = now();
	result = IBV_Init(&argc, argv);
	start = now() - start;
	unlink(machines);

	rewind(messages);
	n = fread(text, 1, sizeof(text) - 1, messages);
	text[n] = '\0';

	if(result != -1)
		bad = printf("FAILED: %s: IBV_Init returned %d\n", c->name, result);

	for(i = 0; i < 2 && c->expected[i] != NULL; i++)
		if(strstr(text, c->expected[i]) == NULL)
			bad = printf("FAILED: %s: no message with '%s'\n", c->name, c->expected[i]);

	if(c->timeout ? (start < 0.95 || start > 3) : start > 0.9)
		bad = printf("FAILED: %s: it took %.2f s\n", c->name, start);

	/* It tries again, but with a pause */
	if(c->lower[0] == ROUTE_ERROR && (routes < 5 || routes > 110))
		bad = printf("FAILED: %s: the route was tried again %ld times in a second\n", c->name, routes);

	if(bad)
		printf("The messages were:\n%s\n", text);
	else
		printf("ok: %s (%.2f s, %ld more attempts of the route)\n", c->name, start, routes);

	fflush(stdout);
	return bad ? 1 : 0;
}

int main(void)
{
	char port[16];
	pid_t pids[NCASES];
	int i, status, failures = 0;

	snprintf(port, sizeof(port), "%d", PORT);
	setenv("IBVX_INIT_PORT", port, 1);
	setenv("IBVX_INIT", "RDMA_CM", 1);
	setenv("IBVX_CONNECT_TIMEOUT", "1", 1);

	/* All at the same time, because nearly all of it is waiting */
	for(i = 0; i < NCASES; i++)
	{
		if((pids[i] = fork()) == 0)
			_exit(run_case(&CASES[i]));

		if(pids[i] == -1)
		{
			perror("fork");
			return 2;
		}
	}

	for(i = 0; i < NCASES; i++)
	{
		if(waitpid(pids[i], &status, 0) == -1 || !WIFEXITED(status) || WEXITSTATUS(status) != 0)
		{
			failures++;
			printf("FAILED: %s%s\n", CASES[i].name, WIFEXITED(status) && WEXITSTATUS(status) == DID_NOT_END ? ": IBV_Init did not end" : "");
		}
	}

	return failures == 0 ? 0 : 1;
}
