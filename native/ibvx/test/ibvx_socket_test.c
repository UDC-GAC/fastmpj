/*
 * Tests of the TCP sockets that IBV_Init uses to exchange the connection data (createSocketTCP). They need no RDMA device.
 * The first one is not run if the machine does not resolve "localhost" to an IPv6 address and then an IPv4 one.
 */
#include <arpa/inet.h>
#include <errno.h>
#include <netdb.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <signal.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

int createSocketTCP(char *server,int port,int passive);
extern int ibvx_connect_timeout;

static int failures = 0;

#define CHECK(cond, what) do { if(!(cond)) { fprintf(stderr, "FAILED: %s\n", what); failures++; } else fprintf(stderr, "ok: %s\n", what); } while(0)

/* "localhost" gives an IPv6 address before an IPv4 one: the first one that a client tries is not the one that a server of IPv4 listens on */
static int localhost_is_ipv6_first(void)
{
	struct addrinfo hints, *res = NULL, *p;
	int first6 = 0, later4 = 0;

	memset(&hints, 0, sizeof(hints));
	hints.ai_family = AF_UNSPEC;
	hints.ai_socktype = SOCK_STREAM;

	if(getaddrinfo("localhost", "0", &hints, &res) != 0)
		return 0;

	for(p = res; p != NULL; p = p->ai_next)
	{
		if(p == res && p->ai_family == AF_INET6)
			first6 = 1;
		else if(first6 && p->ai_family == AF_INET)
			later4 = 1;
	}

	freeaddrinfo(res);
	return first6 && later4;
}

/* A port that nobody listens on (it was free a moment ago) */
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

/* A server that listens on IPv4 only, as the one of ibvx may do */
static int listen_ipv4(int *port)
{
	struct sockaddr_in a;
	socklen_t len = sizeof(a);
	int fd = socket(AF_INET, SOCK_STREAM, 0);

	memset(&a, 0, sizeof(a));
	a.sin_family = AF_INET;
	a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

	if(fd < 0 || bind(fd, (struct sockaddr *)&a, sizeof(a)) != 0 || listen(fd, 8) != 0 || getsockname(fd, (struct sockaddr *)&a, &len) != 0)
	{
		perror("listen_ipv4");
		exit(2);
	}

	*port = ntohs(a.sin_port);
	return fd;
}

static long now_us(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return t.tv_sec * 1000000L + t.tv_nsec / 1000L;
}

static int cmp_long(const void *a, const void *b)
{
	long x = *(const long *)a, y = *(const long *)b;

	return (x > y) - (x < y);
}

/*
 * How long after the server starts to listen a client that was already waiting connects, in microseconds: the median of 5 times. The server starts
 * 105 ms after the client, just after one of the attempts of a client that tries every 50 ms.
 */
static long connection_delay(void)
{
	long delay[5];
	int i;

	for(i = 0; i < 5; i++)
	{
		int port = free_port(), fd, p[2];
		long started = 0;
		pid_t child;

		if(pipe(p) != 0)
		{
			perror("pipe");
			exit(2);
		}

		if((child = fork()) == 0)
		{
			struct sockaddr_in a;
			int l = socket(AF_INET, SOCK_STREAM, 0);
			long t;

			memset(&a, 0, sizeof(a));
			a.sin_family = AF_INET;
			a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
			a.sin_port = htons(port);
			usleep(105000);

			if(l < 0 || bind(l, (struct sockaddr *)&a, sizeof(a)) != 0 || listen(l, 8) != 0)
				_exit(2);

			t = now_us();

			if(write(p[1], &t, sizeof(t)) != sizeof(t))
				_exit(2);

			sleep(5);
			_exit(0);
		}

		fd = createSocketTCP("127.0.0.1", port, 0);
		delay[i] = now_us();

		if(fd < 0 || read(p[0], &started, sizeof(started)) != sizeof(started))
			started = 0;

		delay[i] -= started;

		if(fd >= 0)
			close(fd);

		close(p[0]);
		close(p[1]);
		kill(child, SIGKILL);
		waitpid(child, NULL, 0);
	}

	qsort(delay, 5, sizeof(long), cmp_long);
	fprintf(stderr, "a client that waits for 105 ms connects %ld us after the server listens\n", delay[2]);
	return delay[2];
}

int main(void)
{
	int port, listener, fd;
	pid_t child;
	time_t begin;

	/* A hang is a failure, not a test that never ends */
	alarm(60);

	/* The address that comes first refuses the connection and the next one accepts it */
	if(localhost_is_ipv6_first())
	{
		listener = listen_ipv4(&port);
		fd = createSocketTCP("localhost", port, 0);
		CHECK(fd >= 0, "a client goes on to the IPv4 address when the IPv6 one refuses the connection");

		if(fd >= 0)
			close(fd);

		close(listener);
	}
	else
		fprintf(stderr, "localhost does not resolve to IPv6 first and then IPv4: the test of the refused address is skipped\n");

	/* The listener of ibvx and its clients agree, whichever family the listener took */
	port = free_port();
	listener = createSocketTCP(NULL, port, 1);
	CHECK(listener >= 0, "the passive socket listens");

	if(listener >= 0)
	{
		fd = createSocketTCP("localhost", port, 0);
		CHECK(fd >= 0, "a client connects to the passive socket by name");

		if(fd >= 0)
			close(fd);

		close(listener);
	}

	/* The server is not there yet: the client waits for it */
	port = free_port();

	if((child = fork()) == 0)
	{
		int l, p = port;
		struct sockaddr_in a;

		usleep(500000);
		memset(&a, 0, sizeof(a));
		a.sin_family = AF_INET;
		a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
		a.sin_port = htons(p);
		l = socket(AF_INET, SOCK_STREAM, 0);

		if(l < 0 || bind(l, (struct sockaddr *)&a, sizeof(a)) != 0 || listen(l, 8) != 0)
			_exit(2);

		sleep(5);
		_exit(0);
	}

	fd = createSocketTCP("127.0.0.1", port, 0);
	CHECK(fd >= 0, "a client waits for a server that starts later");

	if(fd >= 0)
		close(fd);

	kill(child, SIGKILL);
	waitpid(child, NULL, 0);

	CHECK(connection_delay() < 25000, "a client that waits does not lose much time after the server starts to listen");

	/* Nobody ever listens: the client gives up after the time that it was given */
	ibvx_connect_timeout = 2;
	port = free_port();
	begin = time(NULL);
	fd = createSocketTCP("127.0.0.1", port, 0);
	CHECK(fd == -1, "a client gives up when nobody accepts the connection");
	CHECK(time(NULL) - begin >= 2 && time(NULL) - begin <= 10, "it gives up after the time that it was given");

	if(fd >= 0)
		close(fd);

	return failures == 0 ? 0 : 1;
}
