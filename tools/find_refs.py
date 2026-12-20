"""Single-process reference scanner over decoded smali files.

Usage: python find_refs.py <smali_root> <index_file> <output_file>
"""
import os
import sys

KEYWORDS = [
    "video_play_list",
    "watermark_free_download_url_list",
    "watermarkFreeDownloadUrlList",
    "downloadUrlList",
    "download_url_list",
    "s:is_recalled",
    "s:recalled",
    "0wW4;->",
    "UpdateDialogTrigger",
    "UpdateHelper",
    "SplashAdServiceImpl",
    "SaveImage",
    "saveImage",
    "save_image",
    "saveVideo",
    "SaveVideo",
    "save_video",
    "downloadVideo",
    "DownloadVideo",
    "Aweme;->getAd()Z",
    "Aweme;->getIsAdAweme()Z",
    "getDownloadWithoutWatermark",
]


def main():
    root, index_file, out_file = sys.argv[1], sys.argv[2], sys.argv[3]
    files = []
    with open(index_file, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip().replace("\\", "/")
            if line.startswith("./"):
                line = line[2:]
            if line.startswith("smali") and line.endswith(".smali"):
                files.append(os.path.join(root, line.replace("/", os.sep)))
    print("files:", len(files), flush=True)
    with open(out_file, "w", encoding="utf-8") as out:
        for n, path in enumerate(files, 1):
            if n % 100000 == 0:
                print("scanned", n, flush=True)
            try:
                with open(path, "r", encoding="utf-8", errors="ignore") as f:
                    data = f.read()
            except Exception:
                continue
            if not any(k in data for k in KEYWORDS):
                continue
            rel = os.path.relpath(path, root)
            for i, line in enumerate(data.splitlines(), 1):
                for k in KEYWORDS:
                    if k in line:
                        out.write(f"{k}\t{rel}\t{i}\t{line.strip()[:220]}\n")
                        break
    print("done", flush=True)


if __name__ == "__main__":
    main()
