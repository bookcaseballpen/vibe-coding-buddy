# 手机识别流程实测：选语种、单模型、VAD、拼词与拦截（Mi 11 Lite，2027-01）

计划第 04 步（docs/plan.md 第 3 节）的结果。设备、构建和方法同 [2027-01-mi11lite.md](2027-01-mi11lite.md)（第 03 步），这里只写新增的部分。**所有音频都是 Windows 语音合成的朗读和人工合成的噪声，不是真人录音，更不是耳语**：下面的错误率只能说明流程在这台手机上工作、选模和拦截的逻辑成立，不能推算耳语效果（那是第 07、17、18 步）。

## 做了什么

应用里现在有一个可复用的识别组件 `asr/Recognizer`（线程封装 `AsrWorker`，设置 `AsrSettings`），流程如下：

1. tinylid 自带的 Silero VAD 量出语音时长（`tinylid_speech`，固定 250 ms 最短片段、前后各补 200 ms，是固定版本里的常量，不能配置），少于 250 ms 或 tinylid 判无语音就拦截（`no-speech`），**不加载任何识别模型**。
2. `tinylid_detect` 在 `zh-Hans,en` 两个候选中选语种：英语用 en-ru-uk 模型，其余有效语音用中文模型。
3. **同一时刻只加载选中的一个识别模型**，换语种时先释放旧的再加载新的。tinylid 加 Silero VAD 常驻。
4. 整段用 `tinyasr_file_*` 解码，beam 显式传 4。固定版本的 `tinyasr.h` 和 `src/ffi.rs` 都写明 beam 0 即默认值 `DEFAULT_BEAM = 4`，所以与 F-3 传入的结果相同，现在不依赖默认值。
5. 按 `join` 标记拼词（中文连写，英文词间一个空格），再做 `TextRules` 的小规则（见下），最后过拦截。
6. 拦截原因：`no-speech`（VAD 不足 250 ms 或无语音）、`empty`（结果为空白）、`no-words`（只有标点或符号，没有字母和数字）。
7. 默认 2 线程并把调用线程绑到大核，做成设置（`AsrSettings`，存在应用私有偏好里，线程数限制在 1–8）。F-3 已测：2 线程最快，4 线程慢 18–47%。本轮全部用 `2b`。

### 拼词和数字规则（`TextRules`）

- 复合技术名：`Type script`、`Java script`、`Git hub`（大小写和一个可有可无的空格不限）写成 `TypeScript`、`JavaScript`、`GitHub`。只认这三个；别的近音错误（如 pull → Pure）不处理，那是模型的错，靠字典补会越补越多。
- **数字规则：中文里统一用阿拉伯数字**，就是模型自己写出来的样子（`3点`、`第12行`）。不把阿拉伯数字改成汉字，也不动词里的汉字数字（一下、第一、两个、三十）。只有连续三个以上逐位念出的汉字数字（二零二七、一二三）才改成数字（2027、123），后面紧跟 十百千万亿 的不改。F-3 里“三点”变成“3点”是按这条规则的正确结果，所以测试句 zh-04 的参考文本改成“3点”（朗读仍读“三点”，见 `scripts/bench_sentences.json` 的 `say` 字段）。
- 这些规则在 JVM 单元测试里逐条覆盖（`TextRulesTest`）。

## 测试集

43 条音频（`scripts/make_bench_clips.ps1` 生成，句子在 `scripts/bench_sentences.json`）：中文 12、英文 14（含 2–4 词的短句）、中英混说 12（含英文占比高的句子，由中文声音朗读）、非语音 5（−60 dBFS 白噪声、−30 dBFS 白噪声、数字静音、100 Hz 风扇式嗡声、键盘式敲击）。同一份输入三次整轮运行（两次按文件名顺序、一次用固定种子打乱顺序，共 3 × 43 条）逐条比较：文本、选语种、概率、拦截结果**完全相同**。

## 结果（第 A 轮，按文件名顺序，`--ez dual true --ei switches 6`）

错误率规则同 F-3（汉字每字一个单位、拉丁词每词一个单位、小写、去标点空格）。

| 组 | 条数 | 平均错误率 % | 音频结束→出文本 P50 / P95 ms |
|---|---:|---:|---:|
| 中文 | 12 | 0.0 | 346 / 435 |
| 英文 | 14 | 2.4 | 177 / 585 |
| 混说 | 12 | 11.5 | 422 / 1498 |
| 全部发出的 | 38 | 4.5 | 331 / 807 |

- 另两轮同样的顺序/打乱顺序：全部 P50 / P95 分别为 330 / 927（第 C 轮，不带额外读数）和 438 / 838（第 B 轮，打乱顺序，语种频繁变化，所以模型切换多）。P95 几乎都是“这一条要先换模型”的那些条。
- 去掉模型加载（同语种连续时的情形）：全部 P50 322 / P95 477 ms（A 轮），334 / 485 ms（B 轮）。
- 中文 CER 0%（zh-04 的“3点”现在与参考一致）。英文的唯一错误是 en-02 “user name”→“username”。混说的主要错误来自合成声音的发音和近音词：mix-04 `Pure Request`（pull 听成 Pure）、mix-07 `get commit the message`、mix-08 `MPM`（npm）和 `Outputs`、mix-09 `user state work`（useState hook）、mix-10 `版本 Branch Merged Feature Branch.`。**mix-03 的 `TypeScript`（F-3 是 `Type script`，28.6%）现在正确**。
- 本轮没有做线程数对比（已在 F-3 测过）。

### 拦截

5 条非语音全部被 VAD 拦截（`no-speech`，VAD 语音 0 ms，每条 15–25 ms，没有加载任何识别模型），3 轮都是 0 条发出。`empty` 和 `no-words` 在单元测试里覆盖；手机上唯一一次 `empty` 是下面的 mix-07（加补读之前）。

### 选语种、低置信度和补读

每条都用中文和英文两个模型各读一遍（`dual`），与 tinylid 的选择比较。混合样本已含英文占比高的句子。下表是**加补读之前**的第 1 轮（38 条有参考文本并选出了模型的条；5 条非语音不在内）。

| tinylid 概率 p | 条数 | 另一个模型读得更好 |
|---|---:|---:|
| 0.00–0.50 | 2 | 0 |
| 0.50–0.80 | 9 | 1（mix-07） |
| 0.80–0.95 | 8 | 0 |
| 0.95–1.00 | 19 | 0 |

- 38 条里只有 1 条选错：mix-07 “把 git commit 的 message 改成 fix login bug。”，tinylid 选英语（p 0.72），英文模型读出**空结果**（被 `empty` 拦截，错误率 100%），中文模型读成 `把 get commit the message 改成 fix login bug。`（20%）。
- 两条低置信度的（en-04 p 0.23，en-08 p 0.33）选对了，另一个模型读出的结果相同。14 条英文句子用中文模型读，错误率都与英文模型相同；反过来 12 条中文句子给英文模型读，错误率都是 100%（125% 一条）。**错的方向不对称**：选成中文比较安全，选成英文会丢内容。
- **决定**：
  - `LOW_CONFIDENCE = 0.5`：p 低于它只在结果里标记（`lowConfidence`）并写进日志，**不因此双路解码**。低 p 的样本都选对了，而唯一选错的 p 是 0.72，阈值抓不到；双路解码每次要多换一次模型（约 0.37 s）再多一次解码，收益为 0。
  - **只在一种情况补读**：选了英文、且英文结果会被 `empty` 或 `no-words` 拦截时，释放英文模型、加载中文模型再读一次，以补读的结果为准（`Recognition.fallback = true`）。平时零开销。mix-07 补读后总耗时 1498 ms（换模型 732 + 解码 697），不补读则是 700 ms 后被拦截、内容丢失。
  - 样本很小（38 条合成语音、1 条选错），这条规则来自一条样本；真人、耳语、英文占比高的实录可能让选错更频繁，到第 07 步要重新统计，再决定是否按低 p 双路解码或改候选策略。

### 模型加载与切换

| 项 | 测量 |
|---|---|
| tinylid + VAD 加载（3 轮 × 冷/热） | 57–69 ms |
| 首次加载一个识别模型（第一条中文 / 英文） | 约 390 ms / 380 ms（文件仍在页缓存里，不是掉电后的真冷启动） |
| 换模型（zh↔en 交替 6 次，每次释放旧的再加载新的） | 401、343、395、342、393、343 ms（A 轮：395、341、391、343、390、343） |
| 只有一个模型时 `dumpsys meminfo`：TOTAL PSS / Native Heap PSS | 191.1 MB / 87.0 MB（F-3 三个模型常驻时 258.8 / 153.2 MB） |

### 内存

| 测量 | A 轮（顺序 + 6 次切换） | B 轮（打乱顺序，语种频繁变化） |
|---|---:|---:|
| 进程 VmHWM 开始时（debug 版界面，未加载） | 130.8 MB | — |
| 进程峰值 VmHWM | 281.1 MB | 297.8 MB |
| 结束时 VmRSS | 241.3 MB | 248.8 MB |

- 峰值比 F-3 三个模型常驻时的 316–325 MB 低约 30–45 MB，换来换模型时每次约 0.37 s。
- 换模型后 VmRSS 没有降到加载前：6 次切换后 241–258 MB（加载前约 150 MB），释放的内存分配器没有还给系统，和 F-3 的观察一致。这是 F-20（原生内存释放）的事，这里没有处理；只是记下**按需加载的“省内存”现在只体现在峰值上，空闲时 RSS 不降**。

## 对 F-3 评审问题的处理

- JNI `transcribe` 不再为每个分片建 Java 局部引用：分片在原生缓冲里拼成一个 UTF-8 字节数组（每片后加 `\n`），一次返回，Kotlin 端再按行拼词。另外 `GetFloatArrayElements`、`GetStringUTFChars`、`NewStringUTF`、`FindClass`、`NewByteArray` 的返回值都检查，失败时立即返回并留下待处理的 `OutOfMemoryError`，先释放已取得的原生资源。该改动编译带 `-Wall -Wextra -Werror`，`libtinyasr.so` 的 SHA-256 不变（`2f97de5e…`），`libtinyasr_jni.so` 13,040 字节。
- `.gitignore` 的 `*.so`、`*.a`、`*.jsonl` 缩到 `android/**`；缓存目录整体已被 `third_party/tinyasr/cache/` 忽略。`tests/repository.test.ts` 增加了一条检查：库和 bench 输出在 android 与缓存下被忽略，在别处（如 `tests/fixtures/*.jsonl`、`protocol/*.jsonl`）不再被忽略。
- JVM 测试新增 `TextScoreTest`、`WavTest`（含截断、多余块、块大小溢出、fmt 块过短、data 在 fmt 之前、半个采样）。它们发现并修掉了 `Wav.samples` 的两个错误：块大小接近 `Int.MAX_VALUE` 时 `body + size` 溢出，越界检查被绕过，随后分配巨大数组（`OutOfMemoryError`）；fmt 块小于 16 字节时读到块外（越界异常而不是 `FormatException`）。

## 没有测、没有做

- 真人录音、低声和气声、办公室噪声、真冷启动、16 KiB 页设备、其他机型、真实的长录音（最长一条约 4.2 s）。
- 长音频下局部引用表不再溢出，靠代码结构保证（没有逐片的 Java 对象）；没有用一段很长的音频在手机上跑过。
- 内存归还（F-20）。

## 复现

```powershell
powershell -NoProfile -File scripts/make_bench_clips.ps1 -OutDir <仓库外的空目录>
adb push <音频目录>/. /data/local/tmp/vcb/clips/
adb shell "run-as io.github.bookcaseballpen.vibecodingbuddy sh -c 'mkdir -p files/bench/clips && rm -f files/bench/clips/* && cp /data/local/tmp/vcb/clips/* files/bench/clips/'"
adb shell am start -n io.github.bookcaseballpen.vibecodingbuddy/.MainActivity --es bench 2b --ez dual true --ei switches 6 --ez hold true
adb shell am start -n io.github.bookcaseballpen.vibecodingbuddy/.MainActivity --es bench 2b --ez shuffle true
adb exec-out run-as io.github.bookcaseballpen.vibecodingbuddy cat files/bench/out/<文件>.jsonl > run.jsonl
python -I scripts/tinyasr_bench_summary.py run.jsonl
```

模型的推送见 [2027-01-mi11lite.md](2027-01-mi11lite.md) 的“复现”。汇总脚本只用标准库，同一输入得到同一输出；百分位用最近秩法。测完删除 `/data/local/tmp/vcb`。
