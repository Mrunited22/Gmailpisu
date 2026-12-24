using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace GmailpisuDesktop;

/// <summary>
/// Penyimpanan lokal terenkripsi DPAPI CurrentUser, mengikuti pola
/// Musepisu Desktop. File di %LOCALAPPDATA%\GmailpisuDesktop\data.json
/// berbentuk amplop JSON:
///   { "format":"gmailpisu-local-encrypted", "version":1,
///     "protection":"DPAPI-CurrentUser", "data":"&lt;base64&gt;" }
/// Tulis atomik (file sementara lalu replace). Bila dekripsi gagal,
/// file asli tidak ditimpa; disalin ke ".rusak-&lt;waktu&gt;" dan
/// pemanggil menerima Error.
/// </summary>
public interface ILocalProtector
{
    string Name { get; }
    byte[] Protect(byte[] plain);
    byte[] Unprotect(byte[] cipher);
}

public sealed class DpapiProtector : ILocalProtector
{
    public string Name => "DPAPI-CurrentUser";
    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("GmailpisuDesktop-local-v1");

    [StructLayout(LayoutKind.Sequential)]
    private struct DataBlob { public int cbData; public IntPtr pbData; }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptProtectData(
        ref DataBlob pDataIn, string? szDataDescr, ref DataBlob pOptionalEntropy,
        IntPtr pvReserved, IntPtr pPromptStruct, int dwFlags, out DataBlob pDataOut);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptUnprotectData(
        ref DataBlob pDataIn, IntPtr ppszDataDescr, ref DataBlob pOptionalEntropy,
        IntPtr pvReserved, IntPtr pPromptStruct, int dwFlags, out DataBlob pDataOut);

    [DllImport("kernel32.dll")]
    private static extern IntPtr LocalFree(IntPtr hMem);

    private const int CryptProtectUiForbidden = 0x1;

    public byte[] Protect(byte[] plain) => Crypt(plain, true);
    public byte[] Unprotect(byte[] cipher) => Crypt(cipher, false);

    private static byte[] Crypt(byte[] input, bool protect)
    {
        if (!OperatingSystem.IsWindows())
            throw new PlatformNotSupportedException("DPAPI hanya tersedia di Windows.");
        var inBlob = new DataBlob { cbData = input.Length, pbData = Marshal.AllocHGlobal(Math.Max(1, input.Length)) };
        var entropyBlob = new DataBlob { cbData = Entropy.Length, pbData = Marshal.AllocHGlobal(Entropy.Length) };
        try
        {
            Marshal.Copy(input, 0, inBlob.pbData, input.Length);
            Marshal.Copy(Entropy, 0, entropyBlob.pbData, Entropy.Length);
            bool ok = protect
                ? CryptProtectData(ref inBlob, "Gmailpisu Desktop", ref entropyBlob,
                    IntPtr.Zero, IntPtr.Zero, CryptProtectUiForbidden, out var outBlob)
                : CryptUnprotectData(ref inBlob, IntPtr.Zero, ref entropyBlob,
                    IntPtr.Zero, IntPtr.Zero, CryptProtectUiForbidden, out outBlob);
            if (!ok)
                throw new InvalidOperationException(
                    $"DPAPI gagal ({(protect ? "enkripsi" : "dekripsi")}), kode error Windows {Marshal.GetLastWin32Error()}.");
            try
            {
                var result = new byte[outBlob.cbData];
                Marshal.Copy(outBlob.pbData, result, 0, outBlob.cbData);
                return result;
            }
            finally { LocalFree(outBlob.pbData); }
        }
        finally
        {
            Marshal.FreeHGlobal(inBlob.pbData);
            Marshal.FreeHGlobal(entropyBlob.pbData);
        }
    }
}

public sealed class LocalReadResult
{
    public string? Text { get; init; }
    public bool FileExists { get; init; }
    public string? Error { get; init; }
    public string? CorruptBackupPath { get; init; }
}

public static class LocalStore
{
    public const string FormatName = "gmailpisu-local-encrypted";
    public static ILocalProtector Protector { get; set; } = new DpapiProtector();

    public static string DataDir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GmailpisuDesktop");
    public static string DataFile => Path.Combine(DataDir, "data.json");

    private static string Stamp() => DateTime.Now.ToString("yyyyMMdd-HHmmss");

    public static string WrapEncrypted(string plainText, ILocalProtector? protector = null)
    {
        protector ??= Protector;
        var cipher = protector.Protect(Encoding.UTF8.GetBytes(plainText));
        var root = new JsonObject
        {
            ["format"] = FormatName,
            ["version"] = 1,
            ["protection"] = protector.Name,
            ["data"] = Convert.ToBase64String(cipher)
        };
        return root.ToJsonString();
    }

    public static string UnwrapEncrypted(string raw, ILocalProtector? protector = null)
    {
        protector ??= Protector;
        var root = JsonNode.Parse(raw) as JsonObject
            ?? throw new InvalidDataException("File data lokal tidak dikenal.");
        if (root["format"]?.GetValue<string>() != FormatName)
            throw new InvalidDataException("Format data lokal tidak dikenal.");
        var data = root["data"]?.GetValue<string>()
            ?? throw new InvalidDataException("Data lokal kosong.");
        return Encoding.UTF8.GetString(protector.Unprotect(Convert.FromBase64String(data)));
    }

    public static LocalReadResult Read()
    {
        if (!File.Exists(DataFile)) return new LocalReadResult { FileExists = false };
        try
        {
            var raw = File.ReadAllText(DataFile, Encoding.UTF8);
            return new LocalReadResult { FileExists = true, Text = UnwrapEncrypted(raw) };
        }
        catch (Exception ex)
        {
            string? backup = null;
            try
            {
                backup = DataFile + ".rusak-" + Stamp();
                File.Copy(DataFile, backup, overwrite: false);
            }
            catch { /* abaikan, error utama tetap dilaporkan */ }
            return new LocalReadResult
            {
                FileExists = true,
                Error = "Data lokal tidak bisa dibuka: " + ex.Message,
                CorruptBackupPath = backup
            };
        }
    }

    public static void Write(string plainText)
    {
        Directory.CreateDirectory(DataDir);
        var tmp = DataFile + ".tmp-" + Guid.NewGuid().ToString("N");
        File.WriteAllText(tmp, WrapEncrypted(plainText), Encoding.UTF8);
        File.Move(tmp, DataFile, overwrite: true);
    }

    private static readonly JsonSerializerOptions JsonOpts = new() { WriteIndented = false };

    public static AppData LoadAppData(out string? error)
    {
        var result = Read();
        error = result.Error;
        if (result.Text == null) return new AppData();
        try
        {
            return JsonSerializer.Deserialize<AppData>(result.Text, JsonOpts) ?? new AppData();
        }
        catch (Exception ex)
        {
            error = "Data lokal rusak: " + ex.Message;
            return new AppData();
        }
    }

    public static void SaveAppData(AppData data) =>
        Write(JsonSerializer.Serialize(data, JsonOpts));
}
