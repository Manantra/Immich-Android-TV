#!/usr/bin/env python3
"""Generate disposable localhost TLS fixtures. Never use these for production."""
import pathlib, subprocess
root=pathlib.Path(__file__).resolve().parent
specs = {'app/src/androidTestAmazonDebug/assets/manual-fixture.p12': ('fixture-only', 'fixture'), 'app/src/test/resources/relay-local-test-only.p12': ('fixture-only', 'fixture')}

for name,(password,alias) in specs.items():
    p=root/name
    p.parent.mkdir(parents=True,exist_ok=True)
    if p.exists(): raise SystemExit("Refusing to overwrite "+name)
    subprocess.run(["keytool","-genkeypair","-alias",alias,"-keyalg","RSA","-keysize","2048","-validity","365","-dname","CN=localhost","-ext","SAN=dns:localhost","-storetype","PKCS12","-keystore",str(p),"-storepass",password,"-keypass",password,"-noprompt"],check=True)
