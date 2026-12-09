#ifndef GRADELAB_PRORES_EXPORT_H
#define GRADELAB_PRORES_EXPORT_H

#include <stdint.h>

typedef int (*ProResProgress)(void *opaque, int percent);

enum ProResInfo {
    ProResWidth, ProResHeight, ProResRateNumerator, ProResRateDenominator,
    ProResFourcc, ProResColorPrimaries, ProResColorTransfer, ProResInfoCount
};

int gradelab_prores_export(const char *source, const char *destination, int hq, int fast_start,
                           ProResProgress progress, void *opaque);
int gradelab_log_proxy(const char *source, const char *destination, int max_long_edge,
                       ProResProgress progress, void *opaque);
int gradelab_log_proxy_available(void);
int gradelab_camera_proxy(const char *source, const char *destination, int max_long_edge,
                          ProResProgress progress, void *opaque);

int gradelab_prores_inspect(const char *path, int64_t info[ProResInfoCount]);

#endif
