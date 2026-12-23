#ifndef _TCP_EXCHANGE_H
#define _TCP_EXCHANGE_H

#include "ibvx_priv.h"

/*
 * Exchange of the connection data over TCP when IBV_Init starts: every process has one connection to rank 0, which gathers the data of all of them and
 * gives each one what it needs. The first three functions are called in this order by all the processes, and return -1 on error (0 otherwise). An error,
 * which includes a process that closes its connection before time, closes all the connections of the process, so that it reaches the others too.
 */

/* Rank 0 starts to listen, and the others do nothing. It goes before anything slow: a process that finds nobody listening has to wait and try again. */
int TCP_ExchangeListen(void);

/*
 * my_data is the data of this process (qp_num is not used) and qp_nums[i] the number of the QP that it has created for process i. On return, conn_data[i]
 * has the data of process i and, in qp_num, the number of the QP that process i has created for this one.
 */
int TCP_ExchangeData(IBV_TCP_Conn_Data *conn_data,const IBV_TCP_Conn_Data *my_data,const uint32_t *qp_nums);

/* No process returns until all of them have called it. It uses the connections of the exchange, and closes them. */
int TCP_ExchangeBarrier(void);

/* For a process that fails between those calls: closes what is open, so that the others do not wait for it */
void TCP_ExchangeClose(void);

#endif /* _TCP_EXCHANGE_H */
