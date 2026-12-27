#ifndef PCM_SAMPLES_H
#define PCM_SAMPLES_H

#include <cstddef>
#include <cstdint>
#include <vector>

// big-endian 16-bit samples as RTP sends them (L16) -> samples of this device
static inline void pcmFromBigEndian(const uint8_t *data, size_t len, std::vector<int16_t> &out) {
    out.resize(len / 2);
    for (size_t i = 0; i < out.size(); i++) out[i] = (int16_t)(data[2 * i] << 8 | data[2 * i + 1]);
}

#endif
