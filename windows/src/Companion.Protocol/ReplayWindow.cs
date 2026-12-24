namespace Companion.Protocol;

/// <summary>
/// Per-direction sequence validation. Sequence zero is reserved; wrap skips zero.
/// A forward distance of 1..2^31-1 is accepted; duplicates and old packets are rejected.
/// </summary>
public sealed class ReplayWindow
{
    private uint _last;

    public uint LastSequence => _last;

    public void Reset() => _last = 0;

    public bool Accept(uint sequence)
    {
        if (sequence == 0) return false;
        uint distance = unchecked(sequence - _last);
        if (distance == 0 || distance > 0x8000_0000u) return false;
        _last = sequence;
        return true;
    }

    /// <summary>Next sequence to send; skips zero after wrap.</summary>
    public static uint Next(uint sequence) => sequence == uint.MaxValue ? 1u : sequence + 1;
}
