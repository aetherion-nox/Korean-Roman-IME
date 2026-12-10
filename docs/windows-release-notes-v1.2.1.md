# Windows 1.2.1

- Based on Windows 1.2.1-beta.1 and retains its candidate-window and input compatibility implementation.
- Expanded shared conjugation coverage and cleaned dictionary edge navigation markers, preserving meaningful internal symbols and Unicode letters.
- Added separate stable and prerelease update detection in Settings, using the Windows release assets only.
- Rebuilds dictionary and conjugation indexes as necessary.
- Includes x64 installer with native x86 compatibility support and SHA-256 checksum.
- Release workflow verifies native tests, upgrade from the signed-off beta installer, and interactive editor, Chrome and Windows Search candidate probes. This does not establish compatibility with every Windows application.
