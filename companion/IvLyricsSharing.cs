using System;
using System.Collections.Generic;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

internal static partial class SpotMusicWindows
{
    internal sealed partial class Bridge
    {
        internal Task SendLyrics(Dictionary<string, object> data, CancellationToken cancellation)
        {
            return Post("playback/ivlyrics", token, data, cancellation);
        }
    }
}

internal sealed partial class CompanionForm
{
    private static readonly HttpClient Helper = new HttpClient(new HttpClientHandler
    {
        UseProxy = false, AllowAutoRedirect = false
    }) { Timeout = TimeSpan.FromSeconds(2), MaxResponseContentBufferSize = 1024 * 1024 };
    private readonly CheckBox shareIv = new CheckBox {
        AutoSize = true, ForeColor = Color.WhiteSmoke, Text = "ivLyrics 가사를 연결한 서버에 공유"
    };
    private readonly Label ivStatus = LabelFor("글자별 싱크 · ivLyrics 데스크탑 오버레이 포트 15124", 9, false);
    private const int MaxOffsetMs = 5000;
    private const int MaxLyricTimeMs = 7200000;
    private static readonly string OffsetFile = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "SpotMusic", "ivlyrics-offset.txt");
    private readonly NumericUpDown ivOffset = new NumericUpDown {
        Minimum = -MaxOffsetMs, Maximum = MaxOffsetMs, Increment = 50, Width = 90,
        BackColor = Field, ForeColor = Color.WhiteSmoke, TextAlign = HorizontalAlignment.Right
    };
    private readonly JavaScriptSerializer ivJson = new JavaScriptSerializer { RecursionLimit = 16 };
    private bool ivBusy;
    private string sentLyrics;
    private string ivTrack;
    private DateTime nextIvRead;
    private int ivGeneration;
    private string anchorTrack;
    private long anchorPosition;
    private DateTime lastMovement;
    private IvLyricsOverlay overlay;
    private bool overlayPortBusy;

    private readonly FlowLayoutPanel ivOptions = new FlowLayoutPanel {
        Visible = false, FlowDirection = FlowDirection.TopDown, AutoSize = true,
        AutoSizeMode = AutoSizeMode.GrowAndShrink, WrapContents = false, Margin = Padding.Empty
    };

    partial void AddPlaybackOptions(FlowLayoutPanel parent)
    {
        parent.Controls.Add(ivOptions);
        var panel = ivOptions;
        panel.Controls.Add(shareIv);
        var offsetRow = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = Padding.Empty };
        var reset = ButtonFor("초기화", false);
        offsetRow.Controls.Add(LabelFor("ivLyrics 오프셋 (ms)", 10, true));
        offsetRow.Controls.Add(ivOffset);
        offsetRow.Controls.Add(reset);
        panel.Controls.Add(offsetRow);
        panel.Controls.Add(LabelFor("음수는 가사를 앞당기고 양수는 늦춥니다.", 9, false));
        panel.Controls.Add(ivStatus);
        LoadIvOffset();
        reset.Click += delegate { ivOffset.Value = 0; };
        ivOffset.ValueChanged += delegate {
            nextIvRead = DateTime.MinValue;
            SaveIvOffset();
        };
        ivOffset.KeyDown += delegate(object sender, KeyEventArgs args) {
            if (args.KeyCode != Keys.Enter) return;
            // Commit typed input without activating the form's Connect button.
            SaveIvOffset();
            args.SuppressKeyPress = true;
        };
        shareIv.Enabled = false;
        shareIv.CheckedChanged += delegate {
            nextIvRead = DateTime.MinValue;
            anchorTrack = null;
            if (shareIv.Checked)
            {
                overlayPortBusy = false;
                try { overlay = new IvLyricsOverlay(); }
                catch (System.Net.Sockets.SocketException) { overlayPortBusy = true; }
                ivStatus.Text = overlayPortBusy ? "포트 15124가 사용 중입니다." : "ivLyrics 데스크탑 오버레이 또는 Helper를 기다리는 중입니다.";
            }
            else
            {
                if (overlay != null) overlay.Dispose();
                overlay = null;
                ivStatus.Text = "가사 공유 꺼짐";
            }
        };
    }

    private void LoadIvOffset()
    {
        try
        {
            int saved;
            if (File.Exists(OffsetFile) && Int32.TryParse(File.ReadAllText(OffsetFile), NumberStyles.Integer,
                CultureInfo.InvariantCulture, out saved))
                ivOffset.Value = Math.Max(-MaxOffsetMs, Math.Min(MaxOffsetMs, saved));
        }
        catch (IOException) { ivStatus.Text = "저장된 ivLyrics 오프셋을 읽지 못했습니다."; }
        catch (UnauthorizedAccessException) { ivStatus.Text = "저장된 ivLyrics 오프셋을 읽지 못했습니다."; }
    }

    private void SaveIvOffset()
    {
        int value = (int)ivOffset.Value;
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(OffsetFile));
            File.WriteAllText(OffsetFile, value.ToString(CultureInfo.InvariantCulture));
        }
        catch (IOException) { ivStatus.Text = "오프셋을 적용했지만 저장하지 못했습니다."; }
        catch (UnauthorizedAccessException) { ivStatus.Text = "오프셋을 적용했지만 저장하지 못했습니다."; }
    }

    partial void SetIvLyricsAvailable(bool available)
    {
        if (!available) {
            if (shareIv.Enabled || shareIv.Checked) OnPlaybackStopped();
            return;
        }
        shareIv.Enabled = true;
        ivOptions.Visible = true;
    }

    partial void OnPlaybackStopped()
    {
        ivOptions.Visible = false;
        ivGeneration++;
        ivBusy = false;
        ivTrack = sentLyrics = null;
        anchorTrack = null;
        shareIv.Checked = false;
        shareIv.Enabled = false;
        ivStatus.Text = "서버에 연결한 뒤 가사 공유를 켜세요.";
    }

    partial void FillPlaybackPosition(SpotMusicWindows.MediaSample sample, CancellationToken cancellation, ref Task pending)
    {
        if (shareIv.Checked && sample.Title.Length != 0 && sample.Playing)
            pending = ReadLyricsPosition(sample, cancellation);
    }

    // The Helper keeps the last received progress after Spotify exits. Only
    // trust its clock after two different positions for the same playing song.
    private async Task ReadLyricsPosition(SpotMusicWindows.MediaSample sample, CancellationToken cancellation)
    {
        if (overlay != null)
        {
            var data = overlay.Lyrics();
            if (MatchesSong(Get(data, "track") as Dictionary<string, object>, sample)
                && UsePosition(sample, overlay.Progress(data))) return;
        }
        using (var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellation))
        {
            timeout.CancelAfter(350);
            try
            {
                using (var lyricsResponse = await Helper.GetAsync("http://127.0.0.1:15123/lyrics/getfull", timeout.Token))
                using (var clockResponse = await Helper.GetAsync("http://127.0.0.1:15123/lyrics/progress", timeout.Token))
                {
                    if (!lyricsResponse.IsSuccessStatusCode || !clockResponse.IsSuccessStatusCode) return;
                    var lyrics = ivJson.DeserializeObject(await lyricsResponse.Content.ReadAsStringAsync()) as Dictionary<string, object>;
                    var clock = ivJson.DeserializeObject(await clockResponse.Content.ReadAsStringAsync()) as Dictionary<string, object>;
                    if (!MatchesSong(Get(lyrics, "track") as Dictionary<string, object>, sample)
                        || !Object.Equals(Get(clock, "isPlaying"), true) || !shareIv.Checked) return;
                    long position;
                    if (!Int64.TryParse(Convert.ToString(Get(clock, "position")), out position)
                        || position < 0 || position > (sample.Duration > 0 ? sample.Duration : 7200000)) return;
                    string current = sample.Title + "\n" + sample.Artist;
                    if (anchorTrack != current)
                    {
                        anchorTrack = current;
                        anchorPosition = position;
                        lastMovement = DateTime.MinValue;
                        return;
                    }
                    if (position != anchorPosition) lastMovement = DateTime.UtcNow;
                    anchorPosition = position;
                    if (DateTime.UtcNow - lastMovement > TimeSpan.FromSeconds(2)) return;
                    sample.Timed = true;
                    sample.Position = position;
                }
            }
            catch (Exception) { cancellation.ThrowIfCancellationRequested(); }
        }
    }

    private static bool UsePosition(SpotMusicWindows.MediaSample sample, Dictionary<string, object> clock)
    {
        long position;
        if (!Object.Equals(Get(clock, "isPlaying"), true) || !Int64.TryParse(Convert.ToString(Get(clock, "position")), out position)
            || position < 0 || position > (sample.Duration > 0 ? sample.Duration : 7200000)) return false;
        sample.Timed = true;
        sample.Position = position;
        return true;
    }

    partial void OnPlaybackSent(SpotMusicWindows.Bridge client, SpotMusicWindows.MediaSample sample, CancellationToken cancellation)
    {
        if (!shareIv.Enabled) return;
        string current = sample.Title + "\n" + sample.Artist + "\n" + sample.Album;
        if (sample.Title.Length == 0)
        {
            if (shareIv.Checked) ivStatus.Text = "Windows에서 Spotify 재생을 기다리는 중입니다.";
            return;
        }
        if (ivTrack != current)
        {
            ivGeneration++;
            ivTrack = current;
            ivBusy = false;
            sentLyrics = null;
            nextIvRead = DateTime.MinValue;
        }
        if (ivBusy || (!shareIv.Checked && sentLyrics == null) || DateTime.UtcNow < nextIvRead) return;
        ivBusy = true;
        RefreshLyrics(client, sample, ivGeneration, cancellation);
    }

    private async void RefreshLyrics(SpotMusicWindows.Bridge client, SpotMusicWindows.MediaSample sample,
        int generation, CancellationToken cancellation)
    {
        try
        {
            var payload = new Dictionary<string, object> { { "title", sample.Title }, { "artist", sample.Artist } };
            string serialized = null;
            if (shareIv.Checked)
            {
                var data = overlay == null ? null : overlay.Lyrics();
                if (!MatchesSong(Get(data, "track") as Dictionary<string, object>, sample))
                {
                    using (var result = await Helper.GetAsync("http://127.0.0.1:15123/lyrics/getfull", cancellation))
                    {
                        if (generation != ivGeneration || cancellation.IsCancellationRequested || !shareIv.Checked) return;
                        result.EnsureSuccessStatusCode();
                        var json = await result.Content.ReadAsStringAsync();
                        if (generation != ivGeneration || !shareIv.Checked) return;
                        data = ivJson.DeserializeObject(json) as Dictionary<string, object>;
                    }
                }
                {
                    var track = Get(data, "track") as Dictionary<string, object>;
                    if (!MatchesSong(track, sample))
                    {
                        ivStatus.Text = "같은 곡을 기다리는 중입니다. Spotify의 ivLyrics에서 가사를 열어 주세요.";
                        return;
                    }
                    var rows = Get(data, "lyrics") as object[];
                    if (!Object.Equals(Get(data, "isSynced"), true) || rows == null || rows.Length == 0)
                    {
                        ivStatus.Text = "ivLyrics에 이 곡의 줄별 싱크가 없습니다.";
                        return;
                    }
                    var lines = new List<Dictionary<string, object>>();
                    int segmented = 0;
                    int offset = (int)ivOffset.Value;
                    bool endedBeforePlayback = false;
                    foreach (object row in rows)
                    {
                        var fields = row as Dictionary<string, object>;
                        string lyric = Get(fields, "text") as string;
                        long? start = ShiftLyricTime(Get(fields, "startTime"), offset, true);
                        long? end = ShiftLyricTime(Get(fields, "endTime"), offset, false);
                        if (lyric == null || !start.HasValue) continue;
                        if (end <= 0 && start <= 0)
                        {
                            endedBeforePlayback = true;
                            continue;
                        }
                        var line = new Dictionary<string, object> {
                            { "text", lyric }, { "startTime", start }, { "endTime", end }
                        };
                        var vocals = Get(fields, "vocals") as Dictionary<string, object>;
                        var lead = Get(vocals, "lead") as Dictionary<string, object>;
                        var vocalStyles = new List<Dictionary<string, object>>();
                        var background = Get(vocals, "background") as object[];
                        var vocalParts = new List<object>();
                        if (background != null && background.Length > 0)
                        {
                            vocalParts.Add(lead);
                            vocalParts.AddRange(background.Take(15));
                        }
                        foreach (object vocal in vocalParts)
                        {
                            var part = vocal as Dictionary<string, object>;
                            string partText = Get(part, "text") as string;
                            if (String.IsNullOrWhiteSpace(partText) || partText.Length > 720) continue;
                            var stylePart = new Dictionary<string, object> { { "text", partText } };
                            CopyAppearance(stylePart, part, null, false);
                            var partUnits = Get(part, "syllables") as object[];
                            if (partUnits != null) stylePart["syllables"] = ForwardUnits(partUnits, offset);
                            vocalStyles.Add(stylePart);
                        }
                        if (vocalStyles.Count > 0) line["vocalParts"] = vocalStyles;
                        var units = Get(fields, "syllables") as object[];
                        if (units == null && vocalStyles.Count == 0) units = Get(lead, "syllables") as object[];
                        CopyAppearance(line, fields, lead, false);
                        if (units != null && units.Length > 0)
                        {
                            var syllables = ForwardUnits(units, offset);
                            if (syllables.Count > 0)
                            {
                                line["syllables"] = syllables;
                                segmented++;
                            }
                        }
                        lines.Add(line);
                    }
                    if (lines.Count == 0 && !endedBeforePlayback) { ivStatus.Text = "ivLyrics 가사 데이터가 비어 있습니다."; return; }
                    if (lines.Count == 0) payload["clear"] = true;
                    else payload["lines"] = lines;
                    serialized = ivJson.Serialize(payload);
                    if (String.Equals(serialized, sentLyrics, StringComparison.Ordinal))
                    {
                        ivStatus.Text = lines.Count == 0 ? "오프셋 적용 후 재생 구간에 표시할 가사가 없습니다."
                            : segmented == 0 ? "ivLyrics 줄별 싱크 공유 중" : "ivLyrics 글자·단어 싱크 포함 · 공유 중";
                        return;
                    }
                    if (Encoding.UTF8.GetByteCount(serialized) > 512000)
                    {
                        ivStatus.Text = "ivLyrics 가사가 서버의 크기 제한을 넘습니다.";
                        return;
                    }
                }
            }
            else payload["clear"] = true;

            await client.SendLyrics(payload, cancellation);
            if (generation != ivGeneration || cancellation.IsCancellationRequested) return;
            sentLyrics = serialized;
            ivStatus.Text = serialized == null ? "가사 공유 꺼짐" : "ivLyrics 가사를 서버에 전달했습니다.";
        }
        catch (SpotMusicWindows.BridgeFailure error)
        {
            if (generation != ivGeneration) return;
            ivStatus.Text = error.Status == 404 ? "서버의 ivLyrics 애드온과 프록시 경로를 확인하세요."
                : error.Status == 412 ? "게임에서 직접 선택한 가사를 표시하고 있습니다."
                : error.Status == 409 ? "서버에서 현재 곡을 확인하고 있습니다."
                : "ivLyrics 공유 실패 (HTTP " + error.Status + ")";
            nextIvRead = DateTime.UtcNow.AddSeconds(error.Status == 409 ? 1 : 8);
        }
        catch (Exception)
        {
            if (generation != ivGeneration || cancellation.IsCancellationRequested) return;
            ivStatus.Text = overlayPortBusy ? "포트 15124가 사용 중입니다. 포트를 비운 뒤 공유를 다시 켜세요."
                : "ivLyrics 데스크탑 오버레이 또는 Helper 연결을 확인하세요.";
            nextIvRead = DateTime.UtcNow.AddSeconds(4);
        }
        finally
        {
            if (generation == ivGeneration)
            {
                ivBusy = false;
                if (nextIvRead <= DateTime.UtcNow) nextIvRead = DateTime.UtcNow.AddSeconds(1);
            }
        }
    }

    private static List<Dictionary<string, object>> ForwardUnits(object[] units, int offset)
    {
        var syllables = new List<Dictionary<string, object>>();
        foreach (object unit in units.Take(360))
        {
            var segment = unit as Dictionary<string, object>;
            long? start = ShiftLyricTime(Get(segment, "startTime"), offset, true);
            if (!(Get(segment, "text") is string) || !start.HasValue) continue;
            var timed = new Dictionary<string, object> {
                { "text", Get(segment, "text") }, { "startTime", start },
                { "endTime", ShiftLyricTime(Get(segment, "endTime"), offset, false) }
            };
            CopyAppearance(timed, segment, null, true);
            syllables.Add(timed);
        }
        return syllables;
    }

    private static void CopyAppearance(Dictionary<string, object> destination, Dictionary<string, object> source,
        Dictionary<string, object> fallback, bool inline)
    {
        CopyAppearanceField(destination, "speaker", inline ? "styleSpeaker" : "speaker", null, source, fallback);
        CopyAppearanceField(destination, "speakerColor", inline ? "styleSpeakerColor" : "speakerColor", "speaker-color", source, fallback);
        CopyAppearanceField(destination, "speakerFallback", inline ? "styleSpeakerFallback" : "speakerFallback", "speaker-fallback", source, fallback);
        CopyAppearanceField(destination, "kind", inline ? "styleKind" : "kind", null, source, fallback);
    }

    private static void CopyAppearanceField(Dictionary<string, object> destination, string name, string primary,
        string alternative, Dictionary<string, object> source, Dictionary<string, object> fallback)
    {
        string value = Get(source, primary) as string;
        if (String.IsNullOrEmpty(value) && alternative != null) value = Get(source, alternative) as string;
        if (String.IsNullOrEmpty(value)) value = Get(fallback, primary) as string;
        if (String.IsNullOrEmpty(value) && alternative != null) value = Get(fallback, alternative) as string;
        if (!String.IsNullOrWhiteSpace(value) && value.Length <= 64) destination[name] = value;
    }

    private static long? ShiftLyricTime(object value, int offset, bool isStart)
    {
        long timestamp;
        if (!Int64.TryParse(Convert.ToString(value, CultureInfo.InvariantCulture), NumberStyles.Integer,
            CultureInfo.InvariantCulture, out timestamp) || timestamp < -MaxLyricTimeMs || timestamp > MaxLyricTimeMs) return null;
        long limit = isStart ? MaxLyricTimeMs - 1L : MaxLyricTimeMs;
        return Math.Max(-MaxLyricTimeMs, Math.Min(limit, timestamp + offset));
    }

    private static bool MatchesSong(Dictionary<string, object> track, SpotMusicWindows.MediaSample sample)
    {
        if (track == null) return false;
        string title = NormalizeSong(Get(track, "title") as string);
        if (title.Length == 0 || title != NormalizeSong(sample.Title)) return false;
        string artist = NormalizeSong(Get(track, "artist") as string);
        string windowsArtist = NormalizeSong(sample.Artist);
        if (artist.Length == 0 || windowsArtist.Length == 0) return false;
        if (artist != windowsArtist && !artist.StartsWith(windowsArtist + ",", StringComparison.Ordinal)
            && !windowsArtist.StartsWith(artist + ",", StringComparison.Ordinal)) return false;
        long duration;
        if (Int64.TryParse(Convert.ToString(Get(track, "duration")), out duration) && duration > 0 && sample.Duration > 0)
        {
            if (duration < 7200 && sample.Duration > 10000) duration *= 1000;
            if (Math.Abs((double)duration - sample.Duration) > 4000) return false;
        }
        return true;
    }

    private static string NormalizeSong(string text)
    {
        return Regex.Replace((text ?? "").Normalize().ToLowerInvariant(), @"\s+", "").Replace(';', ',');
    }
}
