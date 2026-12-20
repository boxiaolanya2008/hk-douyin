"""One-shot keyword scanner over the decoded smali tree.

Usage: python scan_smali.py <smali_root> <index_file> <output_dir>
  index_file: output of `rg --files` run inside smali_root (one path per line)
Writes one index file per keyword into output_dir/<key>.txt
where each line is "path\tline_no\tmatched_snippet".
"""
import os
import sys
from concurrent.futures import ProcessPoolExecutor

KEYWORDS = {
    "no_watermark": ["download_addr", "new_download_addr", "has_watermark", "without_watermark"],
    "video_play_list": ["video_play_list", "0wW4;->", "downloadVideo", "DownloadVideo", "saveVideo", "SaveVideo", "save_video"],
    "recall": ["s:is_recalled", "s:recalled", "recall_role", "isRecalled", "RecallMessage", "onRecallMessage"],
    "ad": [
        "Aweme;->getAd()Z",
        "Aweme;->getIsAdAweme()Z",
        "Aweme;->isAd:Z",
        "Aweme;->getAwemeRawAd()",
        "Aweme;->isAdNearbyCard()Z",
    ],
    "aweme_dl": [
        "Aweme;->downloadWithoutWatermark:Z",
        "Aweme;->preventDownload:Z",
        "getDownloadWithoutWatermark",
    ],
    "save": ["saveVideo", "SaveVideo", "save_video", "downloadVideo", "DownloadVideo"],
    "update": ["UpdateHelper", "UpdateDialog", "AppUpdateManager", "updateDialog"],
    "url_getters": ["VideoUrlModel;->LJJ", "Video;->LJIILIIL", "Video;->LJIILL", "Video;->LJIIIIZZ", "Video;->LJIILJJIL"],
}


def scan(args):
    path, kws = args
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            data = f.read()
    except Exception:
        return []
    hits = []
    if not any(k in data for k in kws):
        return []
    for i, line in enumerate(data.splitlines(), 1):
        for k in kws:
            if k in line:
                hits.append((k, path, i, line.strip()[:200]))
                break
    return hits


def main():
    root, index_file, out = sys.argv[1], sys.argv[2], sys.argv[3]
    os.makedirs(out, exist_ok=True)
    all_kws = sorted({k for v in KEYWORDS.values() for k in v})
    files = []
    with open(index_file, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip().replace("\\", "/")
            if line.startswith("./"):
                line = line[2:]
            if line.startswith("smali") and line.endswith(".smali"):
                files.append(os.path.join(root, line.replace("/", os.sep)))
    print("files:", len(files), flush=True)
    kw2group = {k: g for g, vs in KEYWORDS.items() for k in vs}
    out_files = {g: open(os.path.join(out, g + ".txt"), "w", encoding="utf-8") for g in KEYWORDS}
    done = 0
    with ProcessPoolExecutor(max_workers=8) as ex:
        for hits in ex.map(scan, ((f, all_kws) for f in files), chunksize=500):
            done += 1
            if done % 50000 == 0:
                print("scanned", done, flush=True)
            for k, path, i, line in hits:
                out_files[kw2group[k]].write(f"{k}\t{path}\t{i}\t{line}\n")
    for f in out_files.values():
        f.close()
    print("done")


if __name__ == "__main__":
    main()
