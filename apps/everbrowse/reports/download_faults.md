# Download faults (brief section 3): root cause and regression test
Tests are in app/src/test/.../core/DownloadEngineTest.kt unless noted.

| # | Root cause | Fix | Test |
|---|---|---|---|
| 1 | Only one connection was ever opened | Dynamic segmentation | segmentedDownloadUsesSeveralConnectionsAndMatches |
| 2 | Part file named from a name the server could change | Part file keyed by download id | serverRenameDoesNotLosePartialFile |
| 3 | Part file name had no download id | Same | sameNameDownloadsDoNotShareAFile |
| 4 | Headers lived only in memory | User agent, referer, profile persisted | resumeSendsOriginalHeadersAndIfRange |
| 5 | Range resume had no validator | If-Range plus sample check | changedFileOnResume..., changedFileWithoutValidator... |
| 6 | Pause did not wait for the old writer | New run waits for the old thread | rapidPauseResume |
| 7 | 416 retried without counting | All retries counted | permanentRangeErrorGivesUp |
| 8 | No retry; length never checked | Backoff, network wait, size check | droppedConnectionsAreRetried, truncatedForever..., waitsForNetwork... |
| 9 | State saved rarely | Persisted after data is synced | killedProcessResumesFromDisk |
| 10 | Whole blob as one base64 string | 512 KB chunks to a temporary file | tools/ui_test.py blob download on the emulator |

POST downloads: WebView exposes neither the request body nor the response stream, so urlencoded form
posts are recorded and replayed. Multipart and script-made POSTs are not covered.
