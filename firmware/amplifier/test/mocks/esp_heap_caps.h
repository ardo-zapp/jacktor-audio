#ifndef ESP_HEAP_CAPS_MOCK_H
#define ESP_HEAP_CAPS_MOCK_H

#include <stdlib.h>
#include <stdint.h>

#define MALLOC_CAP_INTERNAL (1 << 0)
#define MALLOC_CAP_8BIT (1 << 1)
inline size_t esp_get_free_heap_size() { return 1024 * 1024; }
inline size_t heap_caps_get_free_size(uint32_t) { return esp_get_free_heap_size(); }
inline void* heap_caps_calloc(size_t count, size_t size, uint32_t) { return calloc(count, size); }
#define MALLOC_CAP_DMA    (1 << 3)
#define MALLOC_CAP_32BIT  (1 << 13)

inline void* heap_caps_malloc(size_t size, uint32_t caps) {
    (void)caps;
    return malloc(size);
}

inline void heap_caps_free(void* ptr) {
    free(ptr);
}

#endif // ESP_HEAP_CAPS_MOCK_H
