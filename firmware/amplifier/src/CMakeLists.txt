FILE(GLOB_RECURSE app_sources
    "${CMAKE_SOURCE_DIR}/src/*.c"
    "${CMAKE_SOURCE_DIR}/src/*.cpp"
)

idf_component_register(
    SRCS ${app_sources}
    INCLUDE_DIRS "../include" "../include/comms" "../include/driver" "../include/driver/kissfft" "../include/power" "../include/state"
    REQUIRES nvs_flash driver esp_timer mbedtls bt cjson esp_adc esp_driver_i2s esp-idf-lib__ads111x esp-idf-lib__ds3231 espressif__ds18b20
)

target_compile_options(${COMPONENT_LIB} PRIVATE -std=gnu++17 -Wall -Werror)
