"""Check conservative WG classification without Android or Root access."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parent
java = Path(os.environ['JAVA_HOME']) / 'bin'
suffix = '.exe' if os.name == 'nt' else ''
with tempfile.TemporaryDirectory(prefix='daednext-diagnostics-') as build:
    subprocess.run([str(java / ('javac' + suffix)), '-encoding', 'UTF-8', '-d', build,
                    str(root / 'src/io/github/quan0505/daednext/TunnelRoutes.java'),
                    str(root / 'tests/TunnelRoutesTest.java')], check=True)
    subprocess.run([str(java / ('java' + suffix)), '-cp', build,
                    'io.github.quan0505.daednext.TunnelRoutesTest'], check=True)
