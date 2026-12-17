#!/bin/sh
# 听页全局翻译朗读：引擎模拟测试（不需要安卓手机）。
# 用假的安卓类和假的 ML Kit 驱动真实的引擎代码，检查 start/done 顺序、停止、递归拦截、缺包提示、诊断不含正文等。
# 需要 JDK 17+。第一次运行会把 org.json 的参考实现克隆到 tools/engine-sim/.json-java（不提交）。
set -e
cd "$(dirname "$0")"
A=../../app/src/main/java/app/tingye
[ -d .json-java ] || git clone --depth 1 https://github.com/stleary/JSON-java .json-java
rm -rf out && mkdir out
javac -nowarn -encoding UTF-8 -d out -sourcepath fake:.json-java/src/main/java \
  src/app/tingye/UT.java src/app/tingye/Sim.java src/app/tingye/Tts.java \
  $A/TingyeTtsService.java $A/Dl.java $A/NetErr.java $A/Keys.java $A/Crash.java $A/Global.java $A/Mt.java $A/SysVoice.java $A/Txt.java $A/Wav.java $A/Audio.java
java -Dstdout.encoding=UTF-8 -cp out app.tingye.UT
java -Dstdout.encoding=UTF-8 -cp out app.tingye.Sim
# 云端声音连接流程（测试并保存、取消、换 Key 失败保留原配置、断开、加密保存）：用真实的 Tts / Keys / Cloud
rm -rf out2 && mkdir out2
javac -nowarn -encoding UTF-8 -d out2 -sourcepath fake:.json-java/src/main/java:$A/../.. src/app/tingye/CloudSim.java
java -Dstdout.encoding=UTF-8 -cp out2 app.tingye.CloudSim
