#include "tcp_exchange.h"
#include "utils.h"
#include <netinet/tcp.h>

extern uint16_t nprocs;
extern uint16_t rank;
extern int *ports;
extern char **process;

static int listener = -1;	/* Rank 0: the socket that listens */
static int *peers = NULL;	/* Rank 0: the connection of each process, -1 if there is none */
static int root = -1;		/* The others: the connection to rank 0 */

void TCP_ExchangeClose(void)
{
	int i;

	if(listener != -1)
		close(listener);

	listener = -1;

	if(peers != NULL)
	{
		for(i=0;i<nprocs;i++)
		{
			if(peers[i] != -1)
				close(peers[i]);
		}

		free(peers);
		peers = NULL;
	}

	if(root != -1)
		close(root);

	root = -1;
}

/* An answer goes at once, it does not wait for the acknowledgement of what was sent before */
static void sendAtOnce(int sock_fd)
{
	int c = 1;

	if(setsockopt(sock_fd,IPPROTO_TCP,TCP_NODELAY,&c,sizeof(c)) == -1)
		perror("TCP_Exchange: setsockopt");
}

static int sendAll(int sock_fd,const void *data,size_t bytes)
{
	const char *p = data;
	ssize_t n;

	while(bytes > 0)
	{
		/* A connection that the other process has closed is an error, not a SIGPIPE */
		if((n=send(sock_fd,p,bytes,MSG_NOSIGNAL)) == -1)
		{
			if(errno == EINTR)
				continue;

			fprintf(stderr,"Rank %u->IBV_Init(): error sending the connection data: %s\n",rank,strerror(errno));
			return -1;
		}

		p += n;
		bytes -= n;
	}

	return 0;
}

static int recvAll(int sock_fd,void *data,size_t bytes)
{
	char *p = data;
	ssize_t n;

	while(bytes > 0)
	{
		if((n=recv(sock_fd,p,bytes,0)) == -1)
		{
			if(errno == EINTR)
				continue;

			fprintf(stderr,"Rank %u->IBV_Init(): error receiving the connection data: %s\n",rank,strerror(errno));
			return -1;
		}

		if(n == 0)
		{
			fprintf(stderr,"Rank %u->IBV_Init(): another process closed its connection before the end of the exchange of the connection data\n",rank);
			return -1;
		}

		p += n;
		bytes -= n;
	}

	return 0;
}

int TCP_ExchangeListen(void)
{
	if(rank != 0)
		return 0;

	return (listener=createSocketTCP(NULL,ports[0],1)) == -1 ? -1 : 0;
}

/* all has the data of each process and qps the QP numbers of all of them, a row of nprocs for each one */
static int gather(IBV_TCP_Conn_Data *all,uint32_t *qps)
{
	IBV_TCP_Conn_Data data;
	int i, sock_fd;

	for(i=1;i<nprocs;i++)
	{
		while((sock_fd=accept(listener,NULL,NULL)) == -1 && errno == EINTR);

		if(sock_fd == -1)
		{
			perror("TCP_ExchangeData(): accept");
			return -1;
		}

		if(recvAll(sock_fd,&data,sizeof(data)) == -1)
		{
			close(sock_fd);
			return -1;
		}

		if(data.rank == 0 || data.rank >= nprocs || peers[data.rank] != -1)
		{
			fprintf(stderr,"Rank %u->IBV_Init(): received the connection data of a process with an invalid or repeated rank: %u\n",rank,data.rank);
			close(sock_fd);
			return -1;
		}

		peers[data.rank] = sock_fd;
		sendAtOnce(sock_fd);

		if(recvAll(sock_fd,&qps[(size_t)data.rank*nprocs],nprocs*sizeof(uint32_t)) == -1)
			return -1;

		all[data.rank] = data;
	}

	return 0;
}

static int exchangeRoot(IBV_TCP_Conn_Data *conn_data,const IBV_TCP_Conn_Data *my_data,const uint32_t *qp_nums)
{
	uint32_t *qps;
	int i, j, result = -1;

	if((peers=(int *)malloc(nprocs*sizeof(int))) == NULL)
	{
		perror("TCP_ExchangeData(): malloc");
		return -1;
	}

	for(i=0;i<nprocs;i++)
		peers[i] = -1;

	if((qps=(uint32_t *)malloc((size_t)nprocs*nprocs*sizeof(uint32_t))) == NULL)
	{
		perror("TCP_ExchangeData(): malloc");
		return -1;
	}

	conn_data[0] = *my_data;
	memcpy(qps,qp_nums,nprocs*sizeof(uint32_t));

	if(gather(conn_data,qps) == 0)
	{
		result = 0;
		close(listener);
		listener = -1;

		/* conn_data has the data of all the processes: only the numbers of the QPs change from one to another. The last ones are those of rank 0 */
		for(i=nprocs-1;i>=0 && result == 0;i--)
		{
			for(j=0;j<nprocs;j++)
				conn_data[j].qp_num = qps[(size_t)j*nprocs+i];

			if(i != 0)
				result = sendAll(peers[i],conn_data,nprocs*sizeof(IBV_TCP_Conn_Data));
		}
	}

	free(qps);
	return result;
}

static int exchangeOther(IBV_TCP_Conn_Data *conn_data,const IBV_TCP_Conn_Data *my_data,const uint32_t *qp_nums)
{
	if((root=createSocketTCP(process[0],ports[0],0)) == -1)
		return -1;

	sendAtOnce(root);

	if(sendAll(root,my_data,sizeof(IBV_TCP_Conn_Data)) == -1 || sendAll(root,qp_nums,nprocs*sizeof(uint32_t)) == -1)
		return -1;

	return recvAll(root,conn_data,nprocs*sizeof(IBV_TCP_Conn_Data));
}

int TCP_ExchangeData(IBV_TCP_Conn_Data *conn_data,const IBV_TCP_Conn_Data *my_data,const uint32_t *qp_nums)
{
	int result = rank == 0 ? exchangeRoot(conn_data,my_data,qp_nums) : exchangeOther(conn_data,my_data,qp_nums);

	if(result == -1)
		TCP_ExchangeClose();

	return result;
}

int TCP_ExchangeBarrier(void)
{
	int i, result = 0;
	char ping = 0;

	if(rank == 0)
	{
		for(i=1;i<nprocs && result == 0;i++)
			result = recvAll(peers[i],&ping,sizeof(ping));

		for(i=1;i<nprocs && result == 0;i++)
			result = sendAll(peers[i],&ping,sizeof(ping));
	}
	else if(sendAll(root,&ping,sizeof(ping)) == -1 || recvAll(root,&ping,sizeof(ping)) == -1)
		result = -1;

	TCP_ExchangeClose();
	return result;
}
