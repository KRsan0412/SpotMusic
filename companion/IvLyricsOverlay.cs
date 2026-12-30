using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;

internal sealed class IvLyricsOverlay : IDisposable
{
    internal const int Port = 15124;
    private readonly TcpListener listener = new TcpListener(IPAddress.Loopback, Port);
    private readonly TcpListener ipv6 = Socket.OSSupportsIPv6 ? new TcpListener(IPAddress.IPv6Loopback, Port) : null;
    private readonly object sync = new object();
    private Dictionary<string, object> lyrics, progress;
    private DateTime progressAt;
    private volatile bool stopped;

    internal IvLyricsOverlay()
    {
        listener.ExclusiveAddressUse = true;
        listener.Start(8);
        try
        {
            if (ipv6 != null)
            {
                ipv6.ExclusiveAddressUse = true;
                ipv6.Start(8);
                StartReceiver(ipv6);
            }
            StartReceiver(listener);
        }
        catch { Dispose(); throw; }
    }

    internal Dictionary<string, object> Lyrics()
    {
        lock (sync) return lyrics;
    }

    internal Dictionary<string, object> Progress(Dictionary<string, object> currentLyrics)
    {
        lock (sync)
        {
            object uri, clockUri;
            if (currentLyrics == null || progress == null || DateTime.UtcNow - progressAt > TimeSpan.FromSeconds(3)
                || !currentLyrics.TryGetValue("trackUri", out uri) || !progress.TryGetValue("trackUri", out clockUri)
                || !(uri is string) || !Equals(uri, clockUri)) return null;
            return progress;
        }
    }

    private void StartReceiver(TcpListener socket)
    {
        new Thread(() => Receive(socket)) { IsBackground = true, Name = "SpotMusic ivLyrics Overlay" }.Start();
    }

    private void Receive(TcpListener socket)
    {
        while (!stopped)
        {
            TcpClient peer;
            try { peer = socket.AcceptTcpClient(); }
            catch (SocketException) { return; }
            catch (InvalidOperationException) { return; }
            using (peer)
            {
                peer.ReceiveTimeout = peer.SendTimeout = 1400;
                try { Handle(peer.GetStream()); }
                catch (IOException) { }
                catch (ArgumentException) { }
                catch (InvalidOperationException) { }
            }
        }
    }

    // The sender uses small HTTP/1.1 JSON requests with Content-Length.
    private void Handle(Stream stream)
    {
        using (var input = new BufferedStream(stream, 8192))
        {
            string[] head = ReadHeaders(input).Split(new[] { "\r\n" }, StringSplitOptions.None);
            string[] request = head[0].Split(' ');
            if (request.Length != 3) return;
            var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            for (int index = 1; index < head.Length; index++)
            {
                int separator = head[index].IndexOf(':');
                if (separator > 0) headers[head[index].Substring(0, separator)] = head[index].Substring(separator + 1).Trim();
            }
            string origin;
            headers.TryGetValue("Origin", out origin);
            if (origin != "https://xpui.app.spotify.com" && origin != "https://open.spotify.com")
            {
                Reply(input, null, "403 Forbidden", "");
                return;
            }
            string path = request[1];
            if (path != "/lyrics" && path != "/progress" && path != "/status")
            {
                Reply(input, origin, "404 Not Found", "");
                return;
            }
            if (request[0] == "OPTIONS" || request[0] == "GET" && path != "/lyrics")
            {
                Reply(input, origin, "200 OK", "{}");
                return;
            }
            string lengthHeader, contentType;
            int length;
            int maximum = path == "/lyrics" ? 1024 * 1024 : 16 * 1024;
            if (request[0] != "POST" || path == "/status"
                || !headers.TryGetValue("Content-Type", out contentType) || !contentType.StartsWith("application/json", StringComparison.OrdinalIgnoreCase)
                || headers.ContainsKey("Transfer-Encoding") || !headers.TryGetValue("Content-Length", out lengthHeader)
                || !Int32.TryParse(lengthHeader, out length) || length <= 0 || length > maximum)
            {
                Reply(input, origin, "400 Bad Request", "");
                return;
            }
            var bytes = new byte[length];
            for (int offset = 0; offset < length;)
            {
                int count = input.Read(bytes, offset, length - offset);
                if (count == 0) return;
                offset += count;
            }
            var parser = new JavaScriptSerializer { MaxJsonLength = maximum, RecursionLimit = 24 };
            var data = parser.DeserializeObject(Encoding.UTF8.GetString(bytes)) as Dictionary<string, object>;
            if (data == null) return;
            lock (sync)
            {
                if (path == "/lyrics") lyrics = data;
                else { progress = data; progressAt = DateTime.UtcNow; }
            }
            Reply(input, origin, "200 OK", "{}");
        }
    }

    private static string ReadHeaders(Stream input)
    {
        var bytes = new byte[8192];
        for (int index = 0; index < bytes.Length; index++)
        {
            int next = input.ReadByte();
            if (next < 0) break;
            bytes[index] = (byte)next;
            if (index >= 3 && bytes[index - 3] == 13 && bytes[index - 2] == 10 && bytes[index - 1] == 13 && next == 10)
                return Encoding.ASCII.GetString(bytes, 0, index - 3);
        }
        throw new IOException("Invalid request headers");
    }

    private static void Reply(Stream stream, string origin, string status, string body)
    {
        string cors = origin == null ? "" : "Access-Control-Allow-Origin: " + origin
            + "\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\nAccess-Control-Allow-Headers: Content-Type"
            + "\r\nAccess-Control-Allow-Private-Network: true\r\nVary: Origin\r\n";
        string response = "HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Type: application/json\r\n"
            + "Cache-Control: no-store\r\n" + cors + "Content-Length: " + body.Length + "\r\n\r\n" + body;
        byte[] bytes = Encoding.ASCII.GetBytes(response);
        stream.Write(bytes, 0, bytes.Length);
        stream.Flush();
    }

    public void Dispose()
    {
        stopped = true;
        listener.Stop();
        if (ipv6 != null) ipv6.Stop();
    }
}
