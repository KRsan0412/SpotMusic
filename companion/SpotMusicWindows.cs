using System;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Windows.Foundation;
using Windows.Media.Control;

internal static partial class SpotMusicWindows
{
    private const long MaxMilliseconds = 7200000;

    [STAThread]
    private static void Main()
    {
        ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        Application.Run(new CompanionForm());
    }

    internal static bool ReadInvitation(string pasted, out Uri endpoint, out string code)
    {
        endpoint = null;
        code = null;
        string[] fields = (pasted ?? "").Trim().Split('|');
        if (fields.Length != 2 || !Regex.IsMatch(fields[1], "^[A-Za-z0-9_-]{32}$") ||
            !Uri.TryCreate(fields[0], UriKind.Absolute, out endpoint) || endpoint.UserInfo.Length != 0 ||
            endpoint.Query.Length != 0 || endpoint.Fragment.Length != 0 || endpoint.AbsolutePath != "/" ||
            (endpoint.Scheme != "https" && (endpoint.Scheme != "http" || endpoint.Host != "127.0.0.1"))) return false;
        code = fields[1];
        return true;
    }

    internal sealed partial class Bridge : IDisposable
    {
        private readonly HttpClient client = new HttpClient(new HttpClientHandler { AllowAutoRedirect = false })
        {
            Timeout = TimeSpan.FromSeconds(5), MaxResponseContentBufferSize = 128000
        };
        private readonly JavaScriptSerializer json = new JavaScriptSerializer();
        internal readonly Uri Origin;
        private string token;

        internal Bridge(Uri origin) { Origin = origin; }

        internal async Task<string> Register(string code, string nickname, CancellationToken cancellation)
        {
            var result = await Pair("register", code, nickname, cancellation);
            return ReadCredential(result, "registration");
        }

        internal async Task Link(string credential, string nickname, Action waiting, CancellationToken cancellation)
        {
            var elapsed = System.Diagnostics.Stopwatch.StartNew();
            while (true)
            {
                try
                {
                    token = ReadCredential(await Pair("connect", credential, nickname, cancellation), "token");
                    return;
                }
                catch (BridgeFailure error)
                {
                    if (error.Status != 409 || elapsed.Elapsed >= TimeSpan.FromMinutes(3)) throw;
                }
                waiting();
                await Task.Delay(1500, cancellation);
            }
        }

        private Task<Dictionary<string, object>> Pair(string flow, string credential, string nickname, CancellationToken cancellation)
        {
            return Post("pair", credential, new Dictionary<string, object> { { "flow", flow }, { "nickname", nickname } }, cancellation);
        }

        private static string ReadCredential(Dictionary<string, object> result, string field)
        {
            object value;
            if (!result.TryGetValue(field, out value) || !(value is string) || !Regex.IsMatch((string)value, "^[A-Za-z0-9_-]{43}$"))
                throw new InvalidOperationException("서버 플러그인을 업데이트한 뒤 다시 시도하세요.");
            return (string)value;
        }

        internal Task<Dictionary<string, object>> Exchange(Dictionary<string, object> payload, CancellationToken cancellation)
        {
            return Post("playback", token, payload, cancellation);
        }

        private async Task<Dictionary<string, object>> Post(string route, string bearer, Dictionary<string, object> payload, CancellationToken cancellation)
        {
            using (var request = new HttpRequestMessage(HttpMethod.Post, new Uri(Origin, "/spotmusic/v1/" + route)))
            {
                request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearer);
                request.Content = new StringContent(json.Serialize(payload), Encoding.UTF8, "application/json");
                using (var response = await client.SendAsync(request, cancellation))
                {
                    if (!response.IsSuccessStatusCode) throw new BridgeFailure((int)response.StatusCode);
                    if (response.StatusCode == HttpStatusCode.NoContent) return new Dictionary<string, object>();
                    return json.DeserializeObject(await response.Content.ReadAsStringAsync()) as Dictionary<string, object>
                        ?? new Dictionary<string, object>();
                }
            }
        }

        public void Dispose() { client.Dispose(); }
    }

    internal sealed class BridgeFailure : Exception
    {
        internal readonly int Status;
        internal BridgeFailure(int status) : base("서버 연결 오류 (HTTP " + status + ")") { Status = status; }
    }

    internal static async Task<MediaSample> ReadPlayback(GlobalSystemMediaTransportControlsSessionManager manager, string source)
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

    internal static Task<T> Complete<T>(IAsyncOperation<T> operation)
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

    internal sealed class MediaSample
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
