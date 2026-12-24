namespace Companion.Net;

public sealed record StatsSnapshot(
    uint PacketsReceived,
    uint PacketsDropped,
    uint AuthenticationFailures,
    uint SequenceGaps,
    uint InputPackets,
    int RttSampleCount,
    int? LastRttMs,
    int MedianRttMs,
    int P95RttMs,
    DateTimeOffset? LastInputAt);

/// <summary>Thread-safe packet/latency counters with a bounded RTT sample window.</summary>
public sealed class ConnectionStatistics
{
    private const int MaxRttSamples = 120;

    private readonly object _gate = new();
    private readonly Queue<int> _rttSamples = new();

    private uint _received;
    private uint _dropped;
    private uint _authFailures;
    private uint _sequenceGaps;
    private uint _inputPackets;
    private DateTimeOffset? _lastInputAt;

    public void RecordReceived()
    {
        lock (_gate) _received++;
    }

    public void RecordDropped(bool authenticationFailure = false)
    {
        lock (_gate)
        {
            _dropped++;
            if (authenticationFailure) _authFailures++;
        }
    }

    public void RecordSequenceGap()
    {
        lock (_gate)
        {
            _sequenceGaps++;
            _dropped++;
        }
    }

    public void RecordInput()
    {
        lock (_gate)
        {
            _inputPackets++;
            _lastInputAt = DateTimeOffset.UtcNow;
        }
    }

    public void RecordRtt(int milliseconds)
    {
        if (milliseconds < 0) return;
        lock (_gate)
        {
            _rttSamples.Enqueue(milliseconds);
            while (_rttSamples.Count > MaxRttSamples) _rttSamples.Dequeue();
        }
    }

    public StatsSnapshot Snapshot()
    {
        lock (_gate)
        {
            int[] sorted = _rttSamples.OrderBy(x => x).ToArray();
            int median = sorted.Length == 0 ? 0 : Percentile(sorted, 0.50);
            int p95 = sorted.Length == 0 ? 0 : Percentile(sorted, 0.95);
            return new StatsSnapshot(
                _received,
                _dropped,
                _authFailures,
                _sequenceGaps,
                _inputPackets,
                sorted.Length,
                sorted.Length == 0 ? null : sorted[^1],
                median,
                p95,
                _lastInputAt);
        }
    }

    private static int Percentile(int[] sorted, double fraction)
    {
        int index = (int)Math.Ceiling(sorted.Length * fraction) - 1;
        return sorted[Math.Clamp(index, 0, sorted.Length - 1)];
    }
}
