// Shield OS - messages of the channel with isolated programs: each text goes after its length.
#pragma once
#include <string>

namespace channel {

inline void put(std::string &o, const std::string &s) {
    for (int i = 0; i < 4; i++) o += (char)((s.size() >> (8 * i)) & 0xff);
    o += s;
}

inline bool take(const std::string &s, size_t &i, std::string &out) {
    if (i > s.size() || s.size() - i < 4) return false;
    size_t n = 0;
    for (int k = 0; k < 4; k++) n |= (size_t)(unsigned char)s[i++] << (8 * k);
    if (n > s.size() - i) return false;
    out = s.substr(i, n);
    i += n;
    return true;
}

}  // namespace channel
