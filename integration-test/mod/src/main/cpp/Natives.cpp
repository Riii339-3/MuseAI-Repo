#include "Natives.hpp"

#include <algorithm>
#include <atomic>
#include <stdexcept>

namespace example {

namespace {
std::atomic<int> counters{0};
}

int NativeMath::add(int a, int b) { return a + b; }

std::vector<std::int64_t> NativeMath::squares(const std::vector<std::int32_t>& values) {
    std::vector<std::int64_t> out;
    for (const std::int64_t v : values) out.push_back(v * v);
    return out;
}

std::vector<bool> NativeMath::invert(std::vector<bool> values) {
    values.flip();
    return values;
}

std::vector<std::vector<std::string>> NativeMath::transpose(const std::vector<std::vector<std::string>>& table) {
    std::vector<std::vector<std::string>> out(table.empty() ? 0 : table[0].size());
    for (const auto& row : table)
        for (std::size_t i = 0; i < row.size(); ++i) out.at(i).push_back(row[i]);
    return out;
}

nb::java::util::List<ServerPlayer> NativeMath::players(const nb::minecraft::server::MinecraftServer& server) {
    return server.getPlayerList().getPlayers();
}

std::vector<ServerPlayer> NativeMath::reversed(std::vector<ServerPlayer> players) {
    std::reverse(players.begin(), players.end());
    return players;
}

void NativeMath::throwFromCpp(const std::string& what) { throw std::runtime_error(what); }

Counter::Counter(int start) : value_(start) {
    if (start < 0) throw std::invalid_argument("negative");
    ++counters;
}
Counter::Counter(const Counter& a, const Counter& b) : Counter(a.value_ + b.value_) {}
Counter::~Counter() { --counters; }
int Counter::next() { return ++value_; }
int Counter::alive() { return counters; }

} // namespace example
