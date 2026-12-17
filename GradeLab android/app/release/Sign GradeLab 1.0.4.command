#!/bin/zsh
set -eu
cd "${0:A:h}"
name=GradeLab-1.0.4-build-8
[[ ! -e "$name.aab" ]] || { echo "Signed file already exists."; exit 1; }
jarsigner -keystore ../../keystore.jks -signedjar "$name.pending" "$name-unsigned.aab" gradelab-upload
jarsigner -verify "$name.pending" | grep 'jar verified'
keytool -printcert -jarfile "$name.pending" | grep -F '64:6D:6E:8E:C5:3E:72:25:47:4E:6C:B0:39:46:78:85:90:DF:49:76:6A:1D:D1:47:88:77:D2:86:26:1A:DF:90'
mv -n "$name.pending" "$name.aab"
echo "Signed and verified $PWD/$name.aab"
