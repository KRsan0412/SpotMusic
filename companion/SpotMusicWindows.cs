using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using Windows.Foundation;
using Windows.Media.Control;

internal static class SpotMusicWindows
{
    private const long MaxMilliseconds = 7200000;
    private static readonly JavaScriptSerializer Json = new JavaScriptSerializer();
    private static volatile bool readingCode;

    private static int Main(string[] args)
    {
        Console.OutputEncoding = new UTF8Encoding(false);
        // This executable is built with the .NET Framework compiler, whose legacy defaults can omit TLS 1.2.
        ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
        bool check = args.Contains("--check");
        string source = args.FirstOrDefault(argument => argument.StartsWith("--source=", StringComparison.OrdinalIgnoreCase));
        if (source != null) source = source.Substring("--source=".Length);
        if (args.Contains("--help"))
        {
            Console.WriteLine("SpotMusicWindows.exe [--source=Spotify] [--check] [--diagnose https://SERVER]");
            Console.WriteLine("SpotMusicWindows.exe --set-key|--clear-key openai|gemini https://SERVER");
            return 0;
        }
        if (args.Length == 3 && (args[0] == "--set-key" || args[0] == "--clear-key"))
        {
            Uri origin;
            if (!ReadOrigin(args[2], out origin)) { Console.WriteLine("Enter only the HTTPS server URL."); return 1; }
            return PersonalAi.Configure(args[1], origin, args[0] == "--clear-key");
        }
        if (args.Length == 2 && args[0] == "--diagnose")
            return Diagnose(args[1]).GetAwaiter().GetResult();
        using (var cancellation = new CancellationTokenSource())
        {
            Console.CancelKeyPress += delegate(object sender, ConsoleCancelEventArgs eventArgs)
            {
                eventArgs.Cancel = !readingCode;
                cancellation.Cancel();
            };
            try
            {
                return Run(check, source, cancellation.Token).GetAwaiter().GetResult();
            }
            catch (OperationCanceledException)
            {
                return 0;
            }
            catch (Exception error)
            {
                Console.Error.WriteLine("SpotMusic could not start: " + error.GetType().Name + " (0x" + error.HResult.ToString("X8") + ").");
                if (!check && !Console.IsInputRedirected)
                {
                    Console.Write("Press Enter to close.");
                    Console.ReadLine();
                }
                return 1;
            }
        }
    }

    private static async Task<int> Run(bool check, string source, CancellationToken cancellation)
    {
        var manager = await Complete(GlobalSystemMediaTransportControlsSessionManager.RequestAsync());
        if (check)
        {
            MediaSample sample = await ReadPlayback(manager, source);
            Console.WriteLine(sample.Title.Length == 0 ? "Windows media session API is available. No matching player is active." :
                "Windows media session API is available. Player reported " + (sample.Timed ? "a playback timeline." : "track metadata without a timeline."));
            return 0;
        }

        Console.WriteLine("SpotMusic | Windows playback");
        Console.WriteLine("Use /lyrics link in Minecraft and click the private message to copy the connection code.");
        Console.WriteLine("The client sends the current track and playback position to the server you pair with.");
        using (var handler = new HttpClientHandler { AllowAutoRedirect = false })
        using (var http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(5), MaxResponseContentBufferSize = 128000 })
        {
            await RunConnections(http, () => ReadPlayback(manager, source), cancellation);
        }
        return 0;
    }

    private static async Task RunConnections(HttpClient http, Func<Task<MediaSample>> readPlayback, CancellationToken cancellation)
    {
        while (!cancellation.IsCancellationRequested)
        {
            Console.Write("Paste a /lyrics link code, or type Q to quit: ");
            string pasted;
            readingCode = true;
            try { pasted = Console.ReadLine(); }
            finally { readingCode = false; }
            if (pasted == null || pasted.Trim().Equals("q", StringComparison.OrdinalIgnoreCase)) return;

            Uri endpoint;
            string code;
            if (!ReadInvitation(pasted, out endpoint, out code))
            {
                Console.WriteLine("Invalid connection code. Run /lyrics link again in Minecraft.");
                continue;
            }
            string token;
            try
            {
                using (var response = await Send(http, endpoint, "pair", code, "{}", cancellation))
                {
                    if (response.StatusCode == HttpStatusCode.Unauthorized)
                    {
                        Console.WriteLine("The connection code expired or was already used. Run /lyrics link again.");
                        continue;
                    }
                    if (!response.IsSuccessStatusCode)
                    {
                        Console.WriteLine(HttpFailure(response.StatusCode));
                        continue;
                    }
                    var reply = Json.Deserialize<Dictionary<string, string>>(await response.Content.ReadAsStringAsync());
                    if (reply == null || !reply.TryGetValue("token", out token) || token == null || !Regex.IsMatch(token, "^[A-Za-z0-9_-]{43}$"))
                        throw new InvalidOperationException("Invalid server reply");
                }
            }
            catch (Exception error)
            {
                cancellation.ThrowIfCancellationRequested();
                Console.WriteLine(ConnectionFailure(error));
                continue;
            }
            Console.WriteLine("Connected to " + endpoint.Authority + ". Keep this window open while playing Minecraft.");
            using (var personal = new PersonalAi(endpoint))
                await StreamPlayback(http, endpoint, token, readPlayback, personal, cancellation);
        }
    }

    private static async Task StreamPlayback(HttpClient http, Uri endpoint, string token, Func<Task<MediaSample>> readPlayback,
        PersonalAi personal, CancellationToken cancellation)
    {
        string lastStatus = "";
        var connectionFailure = new Stopwatch();
        while (!cancellation.IsCancellationRequested)
        {
            string status;
            int delay = 850;
            MediaSample sample;
            try { sample = await readPlayback(); }
            catch (Exception)
            {
                cancellation.ThrowIfCancellationRequested();
                sample = new MediaSample();
            }
            try
            {
                var payload = sample.ToPayload();
                personal.Attach(payload);
                using (var response = await Send(http, endpoint, "playback", token, Json.Serialize(payload), cancellation))
                {
                    if (response.StatusCode == HttpStatusCode.Unauthorized)
                    {
                        Console.WriteLine("Minecraft disconnected. Use /lyrics link to get a new code.");
                        return;
                    }
                    response.EnsureSuccessStatusCode();
                    string body = response.StatusCode == HttpStatusCode.NoContent ? "" : await response.Content.ReadAsStringAsync();
                    personal.Accept(body, payload.ContainsKey("aiReply"), cancellation);
                }
                connectionFailure.Reset();
                if (sample.Title.Length == 0) status = "Waiting for a Windows media player.";
                else if (!sample.Playing) status = "Playback paused.";
                else if (!sample.Timed) status = "Track detected. This player has not reported a seek position.";
                else status = "Syncing playback.";
            }
            catch (Exception)
            {
                cancellation.ThrowIfCancellationRequested();
                if (!connectionFailure.IsRunning) connectionFailure.Start();
                if (connectionFailure.Elapsed >= TimeSpan.FromSeconds(25))
                {
                    Console.WriteLine("The Minecraft server is still unreachable. Use /lyrics link when it is back online.");
                    return;
                }
                status = "Minecraft server unavailable. Retrying...";
                delay = 2800;
            }
            if (status != lastStatus)
            {
                Console.WriteLine(status);
                lastStatus = status;
            }
            await Task.Delay(delay, cancellation);
        }
    }

    private static async Task<HttpResponseMessage> Send(HttpClient http, Uri origin, string route, string bearer, string json,
        CancellationToken cancellation)
    {
        var address = new Uri(origin, "/spotmusic/v1/" + route);
        using (var request = new HttpRequestMessage(HttpMethod.Post, address))
        {
            request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearer);
            request.Content = new StringContent(json, Encoding.UTF8, "application/json");
            return await http.SendAsync(request, cancellation);
        }
    }

    private static bool ReadInvitation(string pasted, out Uri endpoint, out string code)
    {
        endpoint = null;
        code = null;
        if (String.IsNullOrWhiteSpace(pasted)) return false;
        string[] parts = pasted.Trim().Split('|');
        if (parts.Length != 2 || !Regex.IsMatch(parts[1], "^[A-Za-z0-9_-]{32}$") ||
            !ReadOrigin(parts[0], out endpoint)) return false;
        code = parts[1];
        return true;
    }

    private static bool ReadOrigin(string text, out Uri endpoint)
    {
        return Uri.TryCreate(text, UriKind.Absolute, out endpoint) && endpoint.UserInfo.Length == 0 &&
            endpoint.Query.Length == 0 && endpoint.Fragment.Length == 0 && endpoint.AbsolutePath == "/" &&
            (endpoint.Scheme == "https" || (endpoint.Scheme == "http" && endpoint.Host == "127.0.0.1"));
    }

    private static async Task<int> Diagnose(string text)
    {
        Uri endpoint;
        if (!ReadOrigin(text, out endpoint))
        {
            Console.WriteLine("Enter only the server URL, without the connection code.");
            return 1;
        }
        try
        {
            using (var handler = new HttpClientHandler { AllowAutoRedirect = false })
            using (var client = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(10) })
            using (var response = await client.GetAsync(new Uri(endpoint, "/spotmusic/v1/pair")))
            {
                if (response.StatusCode == HttpStatusCode.MethodNotAllowed && response.Content.Headers.Allow.Contains("POST"))
                {
                    Console.WriteLine("SpotMusic bridge reachable. Run /lyrics link and paste a fresh connection code.");
                    return 0;
                }
                Console.WriteLine(HttpFailure(response.StatusCode));
                return 1;
            }
        }
        catch (Exception error)
        {
            Console.WriteLine(ConnectionFailure(error));
            return 1;
        }
    }

    private static string HttpFailure(HttpStatusCode status)
    {
        return "SpotMusic endpoint returned HTTP " + (int)status + " (" + status +
            "). Check the HTTPS address and the Funnel or reverse-proxy route.";
    }

    private static string ConnectionFailure(Exception error)
    {
        if (error is InvalidOperationException) return "SpotMusic returned an invalid pairing reply. Check the proxy route.";
        if (error is OperationCanceledException) return "SpotMusic connection timed out. Check the HTTPS address and whether Funnel is active.";
        for (Exception cause = error; cause != null; cause = cause.InnerException)
        {
            var request = cause as WebException;
            if (request != null) return "SpotMusic network error: " + request.Status + " (0x" + request.HResult.ToString("X8") + ").";
            var socket = cause as System.Net.Sockets.SocketException;
            if (socket != null) return "SpotMusic socket error: " + socket.SocketErrorCode + ".";
        }
        return "SpotMusic connection failed: " + error.GetType().Name + " (0x" + error.HResult.ToString("X8") + ").";
    }

    private static async Task<MediaSample> ReadPlayback(GlobalSystemMediaTransportControlsSessionManager manager, string source)
    {
        var sample = new MediaSample();
        var session = manager.GetCurrentSession();
        if (!String.IsNullOrEmpty(source) && !MatchesSource(session, source))
        {
            session = manager.GetSessions().FirstOrDefault(candidate => MatchesSource(candidate, source));
        }
        if (session == null) return sample;
        var media = await Complete(session.TryGetMediaPropertiesAsync());
        if (media == null || String.IsNullOrWhiteSpace(media.Title)) return sample;

        sample.Title = Clip(media.Title, 140);
        sample.Artist = Clip(String.IsNullOrWhiteSpace(media.Artist) ? media.AlbumArtist : media.Artist, 90);
        sample.Album = Clip(media.AlbumTitle, 140);
        var info = session.GetPlaybackInfo();
        sample.Playing = info != null && info.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
        var timeline = session.GetTimelineProperties();
        if (timeline == null) return sample;

        double duration = (timeline.EndTime - timeline.StartTime).TotalMilliseconds;
        double position = (timeline.Position - timeline.StartTime).TotalMilliseconds;
        sample.Duration = duration > 0 && duration <= MaxMilliseconds ? (long) duration : 0;
        var age = DateTimeOffset.UtcNow - timeline.LastUpdatedTime;
        bool hasTimestamp = age >= TimeSpan.FromSeconds(-2) && age.TotalMilliseconds <= MaxMilliseconds;
        sample.Timed = (sample.Duration > 0 || position > 0 || hasTimestamp) && position >= 0 && position <= MaxMilliseconds;
        if (!sample.Timed) return sample;

        if (sample.Playing && hasTimestamp)
        {
            double rate = info.PlaybackRate ?? 1.0;
            if (rate <= 0 || rate > 4 || Double.IsNaN(rate)) rate = 1.0;
            position += Math.Max(0, age.TotalMilliseconds) * rate;
        }
        sample.Position = (long) Math.Min(sample.Duration > 0 ? sample.Duration : MaxMilliseconds, position);
        return sample;
    }

    private static bool MatchesSource(GlobalSystemMediaTransportControlsSession session, string source)
    {
        return session != null && session.SourceAppUserModelId.IndexOf(source, StringComparison.OrdinalIgnoreCase) >= 0;
    }

    private static Task<T> Complete<T>(IAsyncOperation<T> operation)
    {
        var result = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        operation.Completed = (action, status) =>
        {
            try
            {
                if (status == AsyncStatus.Canceled) result.TrySetCanceled();
                else result.TrySetResult(action.GetResults());
            }
            catch (Exception error)
            {
                result.TrySetException(error);
            }
        };
        return result.Task;
    }

    private static string Clip(string value, int length)
    {
        if (String.IsNullOrWhiteSpace(value)) return "";
        value = value.Trim();
        if (value.Length <= length) return value;
        return value.Substring(0, Char.IsHighSurrogate(value[length - 1]) ? length - 1 : length);
    }

    private sealed class MediaSample
    {
        public string Title = "";
        public string Artist = "";
        public string Album = "";
        public bool Playing;
        public bool Timed;
        public long Position;
        public long Duration;

        public Dictionary<string, object> ToPayload()
        {
            return new Dictionary<string, object> { { "title", Title }, { "artist", Artist }, { "album", Album },
                { "playing", Playing }, { "timed", Timed }, { "positionMs", Position }, { "durationMs", Duration } };
        }
    }
}
