namespace Companion.Core;

public enum LogLevel
{
    Trace = 0,
    Debug = 1,
    Info = 2,
    Warning = 3,
    Error = 4
}

public sealed record LogEntry(DateTimeOffset Timestamp, LogLevel Level, string Category, string Message, Exception? Exception);

/// <summary>Minimal structured logger abstraction; no external logging package required.</summary>
public interface IAppLogger
{
    void Log(LogLevel level, string category, string message, Exception? exception = null);
}

public static class LoggerExtensions
{
    public static void Trace(this IAppLogger logger, string category, string message) =>
        logger.Log(LogLevel.Trace, category, message);

    public static void Debug(this IAppLogger logger, string category, string message) =>
        logger.Log(LogLevel.Debug, category, message);

    public static void Info(this IAppLogger logger, string category, string message) =>
        logger.Log(LogLevel.Info, category, message);

    public static void Warning(this IAppLogger logger, string category, string message, Exception? exception = null) =>
        logger.Log(LogLevel.Warning, category, message, exception);

    public static void Error(this IAppLogger logger, string category, string message, Exception? exception = null) =>
        logger.Log(LogLevel.Error, category, message, exception);
}

/// <summary>Console + optional rolling text-file sink with consistent structured lines.</summary>
public sealed class ConsoleLogger : IAppLogger, IDisposable
{
    private readonly LogLevel _minimum;
    private readonly StreamWriter? _file;
    private readonly object _gate = new();

    public ConsoleLogger(LogLevel minimum = LogLevel.Info, string? logFilePath = null)
    {
        _minimum = minimum;
        if (!string.IsNullOrWhiteSpace(logFilePath))
        {
            string fullPath = Path.GetFullPath(logFilePath);
            Directory.CreateDirectory(Path.GetDirectoryName(fullPath)!);
            _file = new StreamWriter(fullPath, append: true) { AutoFlush = true };
        }
    }

    public void Log(LogLevel level, string category, string message, Exception? exception = null)
    {
        if (level < _minimum) return;

        string line = $"{DateTimeOffset.Now:yyyy-MM-dd HH:mm:ss.fff} [{level,-7}] {category}: {message}";
        lock (_gate)
        {
            Console.WriteLine(line);
            _file?.WriteLine(line);
            if (exception is not null)
            {
                string detail = exception.ToString();
                Console.WriteLine(detail);
                _file?.WriteLine(detail);
            }
        }
    }

    public void Dispose() => _file?.Dispose();
}

/// <summary>In-memory sink used by tests to assert on emitted log records.</summary>
public sealed class MemoryLogger : IAppLogger
{
    private readonly List<LogEntry> _entries = [];
    private readonly object _gate = new();

    public IReadOnlyList<LogEntry> Entries
    {
        get { lock (_gate) return _entries.ToArray(); }
    }

    public void Log(LogLevel level, string category, string message, Exception? exception = null)
    {
        lock (_gate) _entries.Add(new LogEntry(DateTimeOffset.Now, level, category, message, exception));
    }
}
