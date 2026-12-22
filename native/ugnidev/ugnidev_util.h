
#ifndef _Included_ugnidev_util_h
#define _Included_ugnidev_util_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include "ugnidev_ep.h"
#include "ugnidev_req.h"
#include "ugnidev_priv.h"
#include "ugnidev_debug.h"


ugnidev_error_t get_ptag(uint8_t *out_ptag);
ugnidev_error_t get_cookie(uint32_t *out_cookie);
ugnidev_error_t read_hostfile(const char *hostfile, uint32_t num_ranks, ugnidev_endpoint_t *peer_endpoints);
char* get_nic_str(gni_nic_device_t nic_device);
char* get_msg_type_str(ugnidev_msg_type_t msg_type);
char* get_req_state_str(ugnidev_req_state_t state);
char* get_req_type_str(ugnidev_req_type_t type);
ugnidev_error_t register_mem(gni_nic_handle_t nic_hndl, void *addr, size_t len, gni_cq_handle_t dst_cq_hndl, uint32_t flags, gni_mem_handle_t *mem_hndl);
ugnidev_error_t deregister_mem(gni_nic_handle_t nic_hndl, gni_mem_handle_t *mem_hndl);
bool is_aligned(const void *addr, size_t alignment);
bool is_multiple(uint32_t number, uint32_t multiple);
uint32_t check_env_uint32_var(const char* env_var, uint32_t def_value, uint32_t min_value, uint32_t max_value);
int32_t check_env_int32_var(const char* env_var, int32_t def_value, int32_t min_value, int32_t max_value);
bool check_env_bool_var(const char* env_var, bool def_value);
ugnidev_error_t get_max_reg(int32_t used, uint32_t local_num_ranks, uint32_t nic_id, uint8_t ptag, int32_t *mem_reg_max);


#endif

