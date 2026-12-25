# Security check (F5)
- Logging: no Log or println calls with cookies or emails (checked with grep over app/src/main).
- allowBackup=false and fullBackupContent=false.
- Exported: MainActivity (launcher and http/https links); AdminReceiver (guarded by BIND_DEVICE_ADMIN). BootReceiver is now not exported.
- TLS: no onReceivedSslError override, so bad certificates are refused.
- Page bridge: blob chunks accepted only with a random per-download token. A page can call form(), which only affects a later download of the same URL from that tab.
- Backup: AES-256-GCM, Argon2id (46 MiB, 3 passes); password never stored; derived key wrapped by Android Keystore.
- Open: site permission requests are auto-granted (old behaviour, left unchanged).
- Site camera, microphone and location requests are still granted without asking (behaviour from v16). Worth changing later.
