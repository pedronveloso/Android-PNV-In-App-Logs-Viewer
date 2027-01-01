#!/usr/bin/env python3
"""Checks that the sample's release APK has the report screen and none of the developer viewer."""

import sys
from pathlib import Path
from zipfile import ZipFile

VIEWER_MARKERS = (
    b"Lcom/pedronveloso/logviewer/LogViewerKt;",
    b"Lcom/pedronveloso/logviewer/LogViewerOptions;",
    b"Lcom/pedronveloso/logviewer/StatusContentKt;",
    b"pnv_log_details",
    b"pnv_status_not_installed",
)
# Proves the search can see class names at all, so an empty result above means something.
REPORT_MARKER = b"Lcom/pedronveloso/logviewer/report/LogReportScreenKt;"


def main() -> None:
    apk = Path("sample/build/outputs/apk/release/sample-release-unsigned.apk")
    report_found = False
    with ZipFile(apk) as archive:
        for name in archive.namelist():
            content = archive.read(name)
            for marker in VIEWER_MARKERS:
                if marker in content:
                    sys.exit(f"Viewer content found in release APK: {marker.decode()} in {name}")
            report_found = report_found or REPORT_MARKER in content
    if not report_found:
        sys.exit("The report screen is missing from the release APK")


if __name__ == "__main__":
    main()
