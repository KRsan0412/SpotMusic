using System;
using System.Collections.Generic;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;

internal sealed class RegisteredServer
{
    public string Address { get; set; }
    public string Nickname { get; set; }
    public string Credential { get; set; }
    public override string ToString() { return new Uri(Address).Authority + " · " + Nickname; }
}

internal sealed class ServerDirectory
{
    private static readonly string FilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "SpotMusic", "servers.dat");
    private static readonly JavaScriptSerializer Json = new JavaScriptSerializer();
    public string Nickname { get; set; }
    public List<RegisteredServer> Servers { get; set; }

    public ServerDirectory() { Nickname = ""; Servers = new List<RegisteredServer>(); }

    internal static ServerDirectory Load()
    {
        if (!File.Exists(FilePath)) return new ServerDirectory();
        byte[] decoded = ProtectedData.Unprotect(File.ReadAllBytes(FilePath), null, DataProtectionScope.CurrentUser);
        return Json.Deserialize<ServerDirectory>(Encoding.UTF8.GetString(decoded));
    }

    internal void Save()
    {
        byte[] bytes = ProtectedData.Protect(Encoding.UTF8.GetBytes(Json.Serialize(this)), null, DataProtectionScope.CurrentUser);
        string folder = Path.GetDirectoryName(FilePath);
        Directory.CreateDirectory(folder);
        string temporary = Path.Combine(folder, Guid.NewGuid().ToString("N") + ".tmp");
        try
        {
            File.WriteAllBytes(temporary, bytes);
            if (File.Exists(FilePath)) File.Replace(temporary, FilePath, null);
            else File.Move(temporary, FilePath);
        }
        finally { File.Delete(temporary); }
    }
}
