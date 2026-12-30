using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Windows.Media.Control;

internal sealed partial class CompanionForm : Form
{
    partial void AddPlaybackOptions(FlowLayoutPanel panel);
    partial void FillPlaybackPosition(SpotMusicWindows.MediaSample sample, CancellationToken cancellation, ref Task pending);
    partial void OnPlaybackSent(SpotMusicWindows.Bridge client, SpotMusicWindows.MediaSample sample, CancellationToken cancellation);
    partial void OnPlaybackStopped();
    partial void SetIvLyricsAvailable(bool available);
    private static readonly Color Background = Color.FromArgb(18, 17, 26);
    private static readonly Color Card = Color.FromArgb(33, 31, 46);
    private static readonly Color Field = Color.FromArgb(46, 43, 63);
    private static readonly Color Accent = Color.FromArgb(122, 88, 226);
    private static readonly Color Muted = Color.FromArgb(185, 179, 204);
    private readonly TextBox invitation = Input(false);
    private readonly TextBox nickname = Input(false);
    private readonly TextBox secret = Input(true);
    private readonly TextBox source = Input(false);
    private readonly ComboBox provider = Choice();
    private readonly ComboBox model = Choice();
    private readonly ComboBox servers = Choice();
    private readonly Button saveNickname = ButtonFor("닉네임 저장", true);
    private readonly Button addServer = ButtonFor("서버 등록", true);
    private readonly Button removeServer = ButtonFor("목록에서 삭제", false);
    private readonly Button paste = ButtonFor("붙여넣기", false);
    private readonly Button connect = ButtonFor("연결", true);
    private readonly Button disconnect = ButtonFor("연결 끊기", false);
    private readonly Button models = ButtonFor("모델 불러오기", false);
    private readonly Button test = ButtonFor("AI 연결 테스트", false);
    private readonly Button save = ButtonFor("키 저장", true);
    private readonly Button erase = ButtonFor("키 삭제", false);
    private readonly Label connection = LabelFor("연결 대기 중", 11, true);
    private readonly Label song = LabelFor("감지된 음악이 없습니다.", 12, true);
    private readonly Label mode = LabelFor("서버에 연결하면 AI 설정을 불러옵니다.", 10, false);
    private readonly Label aiStatus = LabelFor("", 10, false);
    private readonly Queue<Dictionary<string, object>> controls = new Queue<Dictionary<string, object>>();
    private CancellationTokenSource lifetime;
    private SpotMusicWindows.Bridge bridge;
    private PersonalAi personal;
    private ServerDirectory directory;
    private bool registering;
    private bool ready, personalMode, closing, disconnecting;
    private string lastCatalog = "";
    private const string DefaultModel = "서버 기본 모델";

    internal CompanionForm()
    {
        Text = "SpotMusic";
        BackColor = Background;
        ForeColor = Color.WhiteSmoke;
        Font = new Font("Segoe UI", 10);
        MinimumSize = new Size(570, 620);
        ClientSize = new Size(650, 710);
        StartPosition = FormStartPosition.CenterScreen;
        AutoScaleMode = AutoScaleMode.Dpi;

        var page = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(22), AutoScroll = true, ColumnCount = 1, RowCount = 4 };
        page.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        for (int i = 0; i < 4; i++) page.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        Controls.Add(page);
        page.Controls.Add(LabelFor("SpotMusic", 24, true), 0, 0);
        var linkCard = Section(page, 1, "서버 연결");
        linkCard.Controls.Add(LabelFor("Minecraft 닉네임", 10, true));
        nickname.MaxLength = 64;
        linkCard.Controls.Add(nickname);
        ButtonRow(linkCard, saveNickname);
        linkCard.Controls.Add(LabelFor("서버 등록 · Minecraft의 /lyrics link에서 받은 링크를 입력하세요.", 10, false));
        linkCard.Controls.Add(invitation);
        ButtonRow(linkCard, paste, addServer);
        linkCard.Controls.Add(LabelFor("등록된 서버", 10, true));
        linkCard.Controls.Add(servers);
        ButtonRow(linkCard, connect, disconnect, removeServer);
        linkCard.Controls.Add(connection);

        var playbackCard = Section(page, 2, "현재 재생");
        playbackCard.Controls.Add(song);
        playbackCard.Controls.Add(LabelFor("음악 앱 필터 · 비워 두면 자동 감지", 9, false));
        playbackCard.Controls.Add(source);
        AddPlaybackOptions(playbackCard);

        var aiCard = Section(page, 3, "AI 설정");
        aiCard.Controls.Add(mode);
        provider.Items.AddRange(new object[] { "OpenAI", "Gemini" });
        provider.SelectedIndex = 0;
        aiCard.Controls.Add(provider);
        aiCard.Controls.Add(model);
        ButtonRow(aiCard, models, test);
        aiCard.Controls.Add(LabelFor("개인 API 키", 10, true));
        aiCard.Controls.Add(secret);
        ButtonRow(aiCard, save, erase);
        aiCard.Controls.Add(aiStatus);

        paste.Click += delegate { if (Clipboard.ContainsText()) invitation.Text = Clipboard.GetText(); };
        nickname.TextChanged += delegate { UpdateButtons(); };
        invitation.TextChanged += delegate { UpdateButtons(); };
        servers.SelectedIndexChanged += delegate { UpdateButtons(); };
        saveNickname.Click += delegate { SaveNickname(); };
        addServer.Click += async delegate { await Register(); };
        removeServer.Click += delegate { RemoveServer(); };
        connect.Click += async delegate { await Connect(); };
        disconnect.Click += async delegate { await Disconnect(); };
        provider.SelectionChangeCommitted += delegate {
            Enqueue("select", "");
            lastCatalog = "";
            model.Items.Clear();
            UpdateButtons();
        };
        models.Click += delegate { Enqueue("models", ""); aiStatus.Text = "모델 목록을 요청했습니다."; };
        model.SelectionChangeCommitted += delegate {
            string item = model.SelectedItem as string;
            if (item != null) Enqueue("select", item == DefaultModel ? "default" : item);
        };
        test.Click += delegate { Enqueue("test", ""); aiStatus.Text = "AI 연결을 확인하는 중입니다."; };
        save.Click += delegate { StoreKey(false); };
        erase.Click += delegate {
            if (MessageBox.Show(this, "이 Windows 계정에 저장한 키를 삭제할까요?", Text, MessageBoxButtons.YesNo) == DialogResult.Yes)
                StoreKey(true);
        };
        FormClosing += async delegate(object sender, FormClosingEventArgs args) {
            if (closing || lifetime == null) return;
            args.Cancel = true;
            closing = true;
            await Disconnect();
            Close();
        };
        AcceptButton = connect;
        try { directory = ServerDirectory.Load(); }
        catch (Exception) { connection.Text = "이 Windows 계정의 서버 목록을 읽지 못했습니다."; }
        if (directory != null)
        {
            nickname.Text = directory.Nickname;
            RefreshServers(null);
        }
        UpdateButtons();
    }

    private string Engine { get { return provider.SelectedIndex == 1 ? "gemini" : "openai"; } }
    private bool NicknameSaved
    {
        get { return directory != null && directory.Nickname.Length != 0 && directory.Nickname == nickname.Text.Trim(); }
    }

    private void SaveNickname()
    {
        if (!saveNickname.Enabled) return;
        string previous = directory.Nickname;
        directory.Nickname = nickname.Text.Trim();
        try
        {
            directory.Save();
            RefreshServers(null);
            connection.Text = "Minecraft 닉네임을 저장했습니다.";
        }
        catch (Exception)
        {
            directory.Nickname = previous;
            connection.Text = "Minecraft 닉네임을 저장하지 못했습니다.";
        }
        UpdateButtons();
    }

    private void RefreshServers(RegisteredServer selected)
    {
        servers.Items.Clear();
        foreach (var server in directory.Servers.Where(item => String.Equals(item.Nickname, directory.Nickname, StringComparison.OrdinalIgnoreCase)))
            servers.Items.Add(server);
        if (selected != null) servers.SelectedItem = selected;
        else if (servers.Items.Count > 0) servers.SelectedIndex = 0;
    }

    private async Task Register()
    {
        if (!addServer.Enabled) return;
        Uri origin;
        string code;
        if (!SpotMusicWindows.ReadInvitation(invitation.Text, out origin, out code))
        {
            connection.Text = "Minecraft에서 받은 서버 등록 링크를 확인하세요.";
            return;
        }
        registering = true;
        UpdateButtons();
        connection.Text = "서버를 등록하는 중입니다.";
        try
        {
            using (var client = new SpotMusicWindows.Bridge(origin))
            {
                string credential = await client.Register(code, directory.Nickname, CancellationToken.None);
                var server = new RegisteredServer { Address = origin.AbsoluteUri, Nickname = directory.Nickname, Credential = credential };
                var previous = directory.Servers;
                directory.Servers = previous.Where(item => item.Address != server.Address ||
                    !String.Equals(item.Nickname, server.Nickname, StringComparison.OrdinalIgnoreCase)).ToList();
                directory.Servers.Add(server);
                try { directory.Save(); }
                catch { directory.Servers = previous; throw; }
                invitation.Clear();
                RefreshServers(server);
                connection.Text = "서버를 등록했습니다. 연결 버튼을 누르세요.";
            }
        }
        catch (SpotMusicWindows.BridgeFailure error)
        {
            connection.Text = error.Status == 403 ? "게임에서 안내한 Minecraft 닉네임을 정확히 저장하세요."
                : error.Status == 401 ? "등록 링크가 만료되었습니다. /lyrics link를 다시 실행하세요."
                : error.Status == 429 ? "등록 한도에 도달했습니다. 게임에서 /lyrics revoke 후 다시 등록하세요." : error.Message;
        }
        catch (InvalidOperationException error) { connection.Text = error.Message; }
        catch (Exception) { connection.Text = "서버를 등록하거나 Windows에 저장하지 못했습니다."; }
        finally
        {
            registering = false;
            UpdateButtons();
        }
    }

    private void RemoveServer()
    {
        var server = servers.SelectedItem as RegisteredServer;
        if (!removeServer.Enabled || server == null) return;
        int index = directory.Servers.IndexOf(server);
        directory.Servers.RemoveAt(index);
        try
        {
            directory.Save();
            RefreshServers(null);
            connection.Text = "이 앱의 목록에서 서버를 삭제했습니다.";
        }
        catch (Exception)
        {
            directory.Servers.Insert(index, server);
            connection.Text = "서버 목록을 저장하지 못했습니다.";
        }
    }

    private async Task Connect()
    {
        var server = servers.SelectedItem as RegisteredServer;
        if (!connect.Enabled || server == null) return;
        var origin = new Uri(server.Address);
        lifetime = new CancellationTokenSource();
        disconnecting = false;
        var run = lifetime;
        var client = new SpotMusicWindows.Bridge(origin);
        bridge = client;
        UpdateButtons();
        connection.Text = "서버에 연결하는 중입니다.";
        try
        {
            await client.Link(server.Credential, directory.Nickname,
                () => connection.Text = "Minecraft에서 이 서버에 접속하면 자동으로 연결합니다.", run.Token);
            connection.Text = origin.Authority + " · 연결됨";
            using (var keys = new PersonalAi(origin))
            {
                personal = keys;
                UpdateButtons();
                await Stream(client, keys, run.Token);
            }
        }
        catch (OperationCanceledException) { connection.Text = "연결이 해제되었습니다."; }
        catch (SpotMusicWindows.BridgeFailure error)
        {
            connection.Text = disconnecting ? "연결이 해제되었습니다."
                : error.Status == 401 ? "연결이 종료되었습니다. 다시 연결하고, 계속 실패하면 서버를 다시 등록하세요."
                : error.Status == 403 ? "저장한 닉네임과 접속한 플레이어 닉네임이 다릅니다."
                : error.Status == 409 ? "Minecraft 접속 대기 시간이 지났습니다." : error.Message;
        }
        catch (Exception error) { connection.Text = "서버나 Windows 미디어에 연결하지 못했습니다. (" + error.GetType().Name + ")"; }
        finally
        {
            OnPlaybackStopped();
            client.Dispose();
            bridge = null;
            personal = null;
            lifetime = null;
            disconnecting = false;
            run.Dispose();
            controls.Clear();
            ready = personalMode = false;
            lastCatalog = "";
            secret.Clear();
            mode.Text = "서버에 연결하면 AI 설정을 불러옵니다.";
            song.Text = "감지된 음악이 없습니다.";
            model.Items.Clear();
            UpdateButtons();
        }
    }

    private async Task Stream(SpotMusicWindows.Bridge client, PersonalAi keys, CancellationToken cancellation)
    {
        GlobalSystemMediaTransportControlsSessionManager manager = null;
        try { manager = await SpotMusicWindows.Complete(GlobalSystemMediaTransportControlsSessionManager.RequestAsync()); }
        catch (Exception) { }
        var lastContact = DateTime.UtcNow;
        while (!cancellation.IsCancellationRequested)
        {
            var sample = new SpotMusicWindows.MediaSample();
            if (manager != null)
            {
                try { sample = await SpotMusicWindows.ReadPlayback(manager, source.Text.Trim()); }
                catch (Exception) { }
            }
            if (!sample.Timed)
            {
                Task positionUpdate = null;
                FillPlaybackPosition(sample, cancellation, ref positionUpdate);
                if (positionUpdate != null) await positionUpdate;
            }
            song.Text = sample.Title.Length == 0 ? "감지된 음악이 없습니다."
                : (sample.Artist.Length == 0 ? "" : sample.Artist + " - ") + sample.Title + (sample.Playing ? "" : " · 일시정지");
            var payload = sample.ToPayload();
            payload["companion"] = true;
            var control = controls.Count == 0 ? null : controls.Peek();
            if (control != null) payload["control"] = control;
            keys.Attach(payload);
            try
            {
                var reply = await client.Exchange(payload, cancellation);
                cancellation.ThrowIfCancellationRequested();
                var settings = Get(reply, "settings") as Dictionary<string, object>;
                SetIvLyricsAvailable(!disconnecting && !String.IsNullOrWhiteSpace(Get(settings, "ivLyricsVersion") as string));
                OnPlaybackSent(client, sample, cancellation);
                if (control != null && controls.Count > 0 && ReferenceEquals(controls.Peek(), control)) controls.Dequeue();
                keys.Accept(new System.Web.Script.Serialization.JavaScriptSerializer().Serialize(reply), payload.ContainsKey("aiReply"), cancellation);
                ApplySettings(settings);
                lastContact = DateTime.UtcNow;
                connection.Text = client.Origin.Authority + " · 연결됨";
            }
            catch (SpotMusicWindows.BridgeFailure error)
            {
                if (error.Status == 401 || DateTime.UtcNow - lastContact > TimeSpan.FromSeconds(25)) throw;
                connection.Text = "서버 연결을 다시 시도하는 중입니다.";
            }
            catch (System.Net.Http.HttpRequestException)
            {
                if (DateTime.UtcNow - lastContact > TimeSpan.FromSeconds(25)) throw;
                connection.Text = "네트워크 연결을 다시 시도하는 중입니다.";
            }
            catch (TaskCanceledException)
            {
                if (cancellation.IsCancellationRequested || DateTime.UtcNow - lastContact > TimeSpan.FromSeconds(25)) throw;
                connection.Text = "서버 응답을 기다리는 중입니다.";
            }
            await Task.Delay(850, cancellation);
        }
    }

    private async Task Disconnect()
    {
        var run = lifetime;
        var client = bridge;
        if (run == null || client == null || disconnecting) return;
        disconnecting = true;
        OnPlaybackStopped();
        disconnect.Enabled = false;
        if (personal != null)
        {
            try { await client.Exchange(new Dictionary<string, object> { { "disconnect", true } }, CancellationToken.None); }
            catch (Exception) { }
        }
        if (ReferenceEquals(lifetime, run)) run.Cancel();
    }

    private void ApplySettings(Dictionary<string, object> settings)
    {
        string engine = Get(settings, "engine") as string;
        if (engine == null) return;
        ready = true;
        personalMode = (Get(settings, "mode") as string) == "personal";
        string selected = Get(settings, "model") as string ?? "";
        mode.Text = (personalMode ? "플레이어별 AI · " : "공용 AI · ") + "현재 모델 " + selected;
        bool pendingSelection = controls.Any(item => (string)item["action"] == "select");
        if (!pendingSelection) provider.SelectedIndex = engine == "gemini" ? 1 : 0;
        bool rightEngine = (Get(settings, "modelsEngine") as string) == Engine;
        var catalog = rightEngine ? (Get(settings, "models") as object[] ?? new object[0]).OfType<string>().ToArray() : new string[0];
        string signature = Engine + "|" + String.Join("|", catalog);
        if (lastCatalog != signature)
        {
            lastCatalog = signature;
            model.Items.Clear();
            model.Items.Add(DefaultModel);
            model.Items.AddRange(catalog.Cast<object>().ToArray());
        }
        if (!pendingSelection) model.SelectedItem = model.Items.Contains(selected) ? selected : DefaultModel;
        string status = Get(settings, "status") as string;
        if (controls.Count == 0 && !String.IsNullOrEmpty(status)) aiStatus.Text = status;
        UpdateButtons();
    }

    private void Enqueue(string action, string selection)
    {
        if (!ready || controls.Count >= 6) return;
        controls.Enqueue(new Dictionary<string, object> { { "action", action }, { "engine", Engine }, { "model", selection } });
    }

    private void StoreKey(bool remove)
    {
        if (!secret.Enabled || bridge == null || personal == null) return;
        try
        {
            PersonalAi.SaveKey(Engine, bridge.Origin, remove ? null : secret.Text.Trim());
            secret.Clear();
            personal.Reload(bridge.Origin);
            aiStatus.Text = remove ? "개인 키를 삭제했습니다." : "개인 키를 Windows 계정에 암호화해 저장했습니다.";
        }
        catch (ArgumentException error) { aiStatus.Text = error.Message; }
        catch (Exception) { aiStatus.Text = "개인 키를 저장할 수 없습니다."; }
        UpdateButtons();
    }

    private void UpdateButtons()
    {
        bool idle = lifetime == null && !registering;
        bool saved = NicknameSaved;
        nickname.Enabled = idle;
        saveNickname.Enabled = idle && directory != null && nickname.Text.Trim().Length > 0 && !saved;
        invitation.ReadOnly = !idle || !saved;
        paste.Enabled = idle && saved;
        addServer.Enabled = idle && saved && invitation.Text.Trim().Length > 0;
        servers.Enabled = idle && saved;
        connect.Enabled = removeServer.Enabled = idle && saved && servers.SelectedItem != null;
        disconnect.Enabled = lifetime != null && !closing && !disconnecting;
        models.Enabled = test.Enabled = model.Enabled = provider.Enabled = saved && ready;
        secret.Enabled = save.Enabled = saved && ready && personalMode && bridge != null && bridge.Origin.Scheme == "https";
        erase.Enabled = secret.Enabled && personal != null && personal.HasKey(Engine);
    }

    private static object Get(Dictionary<string, object> map, string key)
    {
        object value;
        return map != null && map.TryGetValue(key, out value) ? value : null;
    }

    private static FlowLayoutPanel Section(TableLayoutPanel page, int row, string title)
    {
        var section = new FlowLayoutPanel { AutoSize = true, FlowDirection = FlowDirection.TopDown, WrapContents = false,
            BackColor = Card, Padding = new Padding(14, 10, 14, 12), Margin = new Padding(0, 6, 0, 6), Dock = DockStyle.Fill };
        section.Controls.Add(LabelFor(title, 13, true));
        page.Controls.Add(section, 0, row);
        return section;
    }

    private static void ButtonRow(FlowLayoutPanel section, params Button[] buttons)
    {
        var row = new FlowLayoutPanel { AutoSize = true, WrapContents = false, Margin = new Padding(0, 0, 0, 2) };
        row.Controls.AddRange(buttons);
        section.Controls.Add(row);
    }

    private static Label LabelFor(string text, int size, bool bold)
    {
        return new Label { Text = text, AutoSize = true, MaximumSize = new Size(500, 0),
            ForeColor = bold ? Color.WhiteSmoke : Muted, Margin = new Padding(3, 2, 3, 4), Font = new Font("Segoe UI", size, bold ? FontStyle.Bold : FontStyle.Regular) };
    }

    private static TextBox Input(bool secret)
    {
        return new TextBox { Width = 450, UseSystemPasswordChar = secret, BackColor = Field, ForeColor = Color.WhiteSmoke, BorderStyle = BorderStyle.FixedSingle };
    }

    private static ComboBox Choice()
    {
        return new ComboBox { Width = 450, DropDownStyle = ComboBoxStyle.DropDownList, FlatStyle = FlatStyle.Flat,
            BackColor = Field, ForeColor = Color.WhiteSmoke };
    }

    private static Button ButtonFor(string text, bool primary)
    {
        var button = new Button { Text = text, AutoSize = true, Height = 30, FlatStyle = FlatStyle.Flat,
            BackColor = primary ? Accent : Field, ForeColor = Color.WhiteSmoke, Padding = new Padding(8, 2, 8, 2) };
        button.FlatAppearance.BorderSize = 0;
        return button;
    }
}
