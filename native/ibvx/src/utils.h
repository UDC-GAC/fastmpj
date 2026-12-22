#ifndef _UTILS_H
#define _UTILS_H

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <sys/socket.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <netinet/in.h>
#include <unistd.h>
#include <sys/time.h>
#include <errno.h>
#include "ibvx_priv.h"

#include <stdint.h>

int ComputeRecvBuffers(uint64_t budgetBytes,int sendBuffers,uint32_t slotBytes,int peers,int minBuffers,int maxBuffers);
int createSocketTCP(char *server,int port,int passive);
int readConfigurationFile(const char *file);
int readMachineFile(const char *fileName);
void checkEnvironment();
void printConfiguration();                                                        
double dclock_usec();
double dclock_sec();
int SearchRDMASocket(IBV_RDMA_CM_Conn_Data *data, struct rdma_cm_id *socket, int rank);           
int ConvertInitMethod2Number(char *init);                                                
char* ConvertNumber2InitMethod(int init);                                                

#endif /* _UTILS_H */
