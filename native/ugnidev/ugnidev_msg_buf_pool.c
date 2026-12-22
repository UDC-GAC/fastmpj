
#include "ugnidev_msg_buf_pool.h"


bool empty_msg_buf_pool(ugnidev_msg_buf_pool_t *pool)
{
	bool result = (pool->first == NULL)? true : false;
	return result;
}

ugnidev_error_t create_msg_buf_pool(ugnidev_msg_buf_pool_t *pool, size_t max_size, size_t size, size_t buf_len)
{
	ugnidev_error_t rc;
	int i, num_buf;

	/* Error check */
	if(pool == NULL || size == 0 || buf_len == 0 || buf_len > size || size > max_size)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	pool->max_size = max_size;
	pool->size = 0;
	pool->buf_len = buf_len;	
	pool->first = NULL;
	pool->last = NULL;
	num_buf = (uint32_t) size / buf_len;

	for(i=0; i<num_buf; i++)
	{
		rc = insert_new_msg_buf(pool);
		if(rc != UGNIDEV_OK)
			return rc;
	}

	if(pool->size > size)
		ERROR(UGNIDEV_ERR_INTERNAL, "Incorrect initial size (pool->size %u, size %u)", pool->size, size);

	if(pool->num_buf != num_buf)
		ERROR(UGNIDEV_ERR_INTERNAL, "Incorrect number of buffers (pool->num_buf %u, num_buf %u)", pool->num_buf, num_buf);

	LOG_INFO("Buffer pool created: initial size %d, max_size %d, buf_len %d, num_buf %u (entry size %u)", pool->size, pool->max_size, pool->buf_len, pool->num_buf, sizeof(ugnidev_msg_buf_t));

	return UGNIDEV_OK;
}

ugnidev_error_t insert_new_msg_buf(ugnidev_msg_buf_pool_t *pool)
{
        ugnidev_msg_buf_t *new_buf = NULL;

	if ((pool->size + pool->buf_len) > pool->max_size)
		ERROR(UGNIDEV_ERR_OUT_OF_RESOURCE, "The maximum size of this pool has been reached (%u)", pool->max_size);

	new_buf = (ugnidev_msg_buf_t*)malloc(sizeof(ugnidev_msg_buf_t));

        if(new_buf == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "malloc returned error %d: %s", errno, strerror(errno));

	new_buf->buf_addr = (void*)malloc(pool->buf_len);

        if(new_buf->buf_addr == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "malloc returned error %d: %s", errno, strerror(errno));

	if(is_aligned(new_buf->buf_addr, 4) == false)
		ERROR(UGNIDEV_ERR_INTERNAL, "MSG buf_addr 0x%x is not 4-byte aligned", new_buf->buf_addr);

	new_buf->buf_len = pool->buf_len;
	new_buf->registered = false;
	new_buf->cached = false;
	new_buf->from_pool = true;
        new_buf->next = NULL;

        if(empty_msg_buf_pool(pool))
                pool->first = new_buf;
        else
                pool->last->next = new_buf;

        pool->last = new_buf;
	pool->size = pool->size + pool->buf_len;
	pool->num_buf++;

	LOG_DEBUG("New msg buf 0x%x: buf_addr 0x%x, buf_len %u, num_buf %u", new_buf, new_buf->buf_addr, new_buf->buf_len, pool->num_buf);

        return UGNIDEV_OK;
}

ugnidev_error_t register_msg_buf_pool(ugnidev_msg_buf_pool_t *pool, gni_nic_handle_t nic_hndl, gni_cq_handle_t dst_cq_hndl)
{
	ugnidev_error_t rc;
	ugnidev_msg_buf_t *current;
	int i, count = 0;

 	if(empty_msg_buf_pool(pool))
                return UGNIDEV_OK;

	current = pool->first;

        while(current != NULL)
        {
		/* Register the memory associated for the message buffer with the NIC */
		rc = register_mem(nic_hndl, current->buf_addr, current->buf_len, dst_cq_hndl, GNI_MEM_READWRITE | GNI_MEM_RELAXED_PI_ORDERING, &current->mem_handle);
		if (rc != UGNIDEV_OK)
			return rc;

		current->registered = true;
		count++;
                current = current->next;
        }

	LOG_TRACE("Buffer pool registered (num_buf %u)", count);

	return UGNIDEV_OK;
}

ugnidev_error_t deregister_msg_buf_pool(ugnidev_msg_buf_pool_t *pool, gni_nic_handle_t nic_hndl)
{
	ugnidev_error_t rc;
	ugnidev_msg_buf_t *current;
	int i, count = 0;

 	if(empty_msg_buf_pool(pool))
                return UGNIDEV_OK;

	current = pool->first;

        while(current != NULL)
        {
		/* Deregister the memory associated for the message buffer with the NIC */
		rc = deregister_mem(nic_hndl, &current->mem_handle);
		if (rc != UGNIDEV_OK)
			return rc;

		current->registered = false;
		count++;
                current = current->next;
        }

	LOG_TRACE("Buffer pool deregistered (num_buf %u)", count);

	return UGNIDEV_OK;
}

void destroy_msg_buf_pool(ugnidev_msg_buf_pool_t *pool)
{
	ugnidev_msg_buf_t *current;
	int i, count = 0;

        if(empty_msg_buf_pool(pool))
                return;

        current = pool->first;

        while(current != NULL)
        {
                pool->first = current->next;
		free(current->buf_addr);
                free(current);
		count++;
                current = pool->first;
        }

	pool->first = NULL;
        pool->last  = NULL;
	pool->max_size = 0;
	pool->size = 0;
	pool->buf_len = 0;
	pool->num_buf = 0;

	LOG_INFO("Buffer pool destroyed (num_buf %u)", count);
}

ugnidev_msg_buf_t* get_msg_buf(ugnidev_msg_buf_pool_t *pool)
{
	ugnidev_msg_buf_t *buf = NULL;

	if(empty_msg_buf_pool(pool))
		return NULL;

	buf = pool->first;
	pool->first = pool->first->next;

	if (buf->next == NULL)
		pool->last = NULL;

	LOG_TRACE("Got msg buffer 0x%x (buf_addr 0x%x)",buf, buf->buf_addr);

	return buf;
}

void put_msg_buf(ugnidev_msg_buf_pool_t *pool, ugnidev_msg_buf_t *buf)
{
	buf->next = NULL;

	if(empty_msg_buf_pool(pool))
		pool->first = buf;
	else
		pool->last->next = buf;

	pool->last = buf;

	LOG_TRACE("Put msg buffer 0x%x (buf_addr 0x%x)",buf, buf->buf_addr);
}

