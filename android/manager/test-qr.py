"""Compile and run pure-JVM QR decoder & ScanPayload tests without Android SDK."""
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent
JAVA = Path(os.environ.get('JAVA_HOME', '')) / 'bin'


def tool(name):
    return str(JAVA / (name + ('.exe' if os.name == 'nt' else ''))) if JAVA.exists() else name


with tempfile.TemporaryDirectory(prefix='daednext-qr-test-') as td:
    sources = [
        str(ROOT / 'src/io/github/quan0505/daednext/QrCodeDecoder.java'),
        str(ROOT / 'src/io/github/quan0505/daednext/ScanPayload.java'),
        str(ROOT / 'tests/QrScanTest.java'),
    ]
    subprocess.run([tool('javac'), '-encoding', 'UTF-8', '-d', td, *sources], check=True)
    subprocess.run([tool('java'), '-cp', td, 'io.github.quan0505.daednext.QrScanTest'], check=True)
