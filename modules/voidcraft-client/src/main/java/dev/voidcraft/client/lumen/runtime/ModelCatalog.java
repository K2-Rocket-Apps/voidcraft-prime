package dev.voidcraft.client.lumen.runtime;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * Every program and model the ship computer may download to the player's machine (ADR-0136 D10), each pinned to one
 * exact file: its official source, its size, its SHA-256 and its licence. Nothing here is fetched until the player
 * approves a {@link DownloadPlan} built from these entries, and a file whose bytes do not hash to the value below is
 * deleted rather than used.
 *
 * <p>Sources, all verified on 2026-10-24:
 * <ul>
 *   <li>{@code llama-server}: llama.cpp release b11840's official GitHub release archives (MIT). Sizes and hashes are
 *       of the archives downloaded from that release; each archive's {@code llama-server --version} reported build
 *       11840, commit 36e36e63a.</li>
 *   <li>sherpa-onnx 2.0.0 (Apache-2.0): the official {@code sherpa-onnx-bin} and {@code sherpa-onnx-core} wheels on
 *       PyPI. A {@code py3-none} wheel is a plain zip of native programs and libraries, so no Python is needed, but
 *       unpacking one is not quite installing it: see {@link #sherpaCoreDataDirectory}. URLs, sizes and hashes are
 *       PyPI's own JSON for version 2.0.0, and matched the downloaded wheels.</li>
 *   <li>Models: Hugging Face repositories at a pinned commit, so a later push to the repository cannot change what a
 *       URL serves. Sizes and hashes are the repository tree's LFS records at that commit; the three small files LFS
 *       does not hold were hashed after download.</li>
 * </ul>
 *
 * <p>CUDA builds of llama.cpp are not listed: they were not hashed, and the Vulkan builds cover NVIDIA, AMD and Intel
 * GPUs on Windows and Linux, while Metal is built into the macOS arm64 build. The Vulkan build was run on Windows with
 * an RTX 4070 Laptop GPU and a Radeon 780M on 2026-10-24; {@link #recommend}'s GPU figures are from those runs.
 */
public final class ModelCatalog {

    /** The llama.cpp release every {@code llama-server} build comes from. */
    public static final String LLAMA_RELEASE = "b11840";

    /** The sherpa-onnx release the speech programs come from. */
    public static final String SHERPA_VERSION = "2.0.0";

    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]*");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern RELATIVE_PATH = Pattern.compile("([A-Za-z0-9._+-]+/)*[A-Za-z0-9._+-]+");

    private static final long MIB = 1L << 20;
    private static final long GIB = 1L << 30;

    private ModelCatalog() {
    }

    /** How a {@code llama-server} build runs the model. */
    public enum Accelerator {
        /** On the processor only. */
        CPU,
        /** On a GPU through Vulkan, falling back to the processor where no Vulkan device loads. */
        VULKAN,
        /** On Apple silicon's GPU through Metal. */
        METAL
    }

    /** What a model does. */
    public enum Kind {
        /** A language model {@code llama-server} serves (and, for some, hears audio). */
        LANGUAGE,
        /** A text-to-speech voice sherpa-onnx speaks with. */
        SPEECH_SYNTHESIS,
        /** A speech recognizer sherpa-onnx transcribes with. */
        SPEECH_RECOGNITION,
        /** A keyword spotter sherpa-onnx listens for the wake word with. */
        KEYWORD_SPOTTING
    }

    /**
     * One file to download.
     *
     * @param fileName the name it is saved under
     * @param url where it comes from: HTTPS, ending with the file name
     * @param sizeBytes its exact size
     * @param sha256 its SHA-256, lower-case hex
     * @param licence the name of the licence it is distributed under
     */
    public record CatalogFile(String fileName, URI url, long sizeBytes, String sha256, String licence) {

        public CatalogFile {
            Objects.requireNonNull(url, "url");
            if (fileName == null || !FILE_NAME.matcher(fileName).matches()) {
                throw new IllegalArgumentException("a catalog file name is one plain name: " + fileName);
            }
            if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getRawQuery() != null
                    || !url.getPath().endsWith("/" + fileName)) {
                throw new IllegalArgumentException("a catalog file is an HTTPS URL ending with its name: " + url);
            }
            if (sizeBytes <= 0) {
                throw new IllegalArgumentException("a catalog file has a size: " + fileName);
            }
            if (sha256 == null || !SHA256.matcher(sha256).matches()) {
                throw new IllegalArgumentException("a catalog file has a lower-case SHA-256: " + fileName);
            }
            if (licence == null || licence.isBlank()) {
                throw new IllegalArgumentException("a catalog file names its licence: " + fileName);
            }
        }

        /** @return the host the download starts at */
        public String host() {
            return url.getHost().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * A runtime build: archives to download and unpack into one directory, and where its programs are inside it.
     *
     * @param id a stable name, also its directory under {@code bin/llama} or {@code bin/sherpa}
     * @param component {@code llama-server} or {@code sherpa-onnx}
     * @param version the upstream release
     * @param platform what it runs on
     * @param accelerator how {@code llama-server} runs the model; {@link Accelerator#CPU} for sherpa-onnx
     * @param archives the archives, unpacked in order into the same directory
     * @param programs each program's path inside the unpacked directory, by program name
     * @param libraryDirectory the directory of its shared libraries inside the unpacked directory ({@code ""} for the
     *     root)
     */
    public record RuntimeBuild(String id, String component, String version, Platform platform, Accelerator accelerator,
            List<CatalogFile> archives, Map<String, String> programs, String libraryDirectory) {

        public RuntimeBuild {
            requireId(id);
            Objects.requireNonNull(component, "component");
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(platform, "platform");
            Objects.requireNonNull(accelerator, "accelerator");
            archives = List.copyOf(archives);
            programs = Map.copyOf(programs);
            Objects.requireNonNull(libraryDirectory, "libraryDirectory");
            if (archives.isEmpty() || programs.isEmpty()) {
                throw new IllegalArgumentException("a build has archives and programs: " + id);
            }
            for (String path : programs.values()) {
                requireRelative(path);
            }
            if (!libraryDirectory.isEmpty()) {
                requireRelative(libraryDirectory);
            }
        }

        /**
         * @param name a program's name, such as {@code llama-server}
         * @return its path inside the unpacked build, when the build has it
         */
        public Optional<String> program(String name) {
            return Optional.ofNullable(programs.get(name));
        }

        /** @return the bytes all its archives take to download */
        public long downloadBytes() {
            return archives.stream().mapToLong(CatalogFile::sizeBytes).sum();
        }
    }

    /**
     * A model: the files {@code llama-server} or sherpa-onnx loads, all saved in {@code models/<id>}.
     *
     * @param id a stable name, also its directory
     * @param name what the settings screen calls it
     * @param kind what it does
     * @param source the repository and pinned commit its files come from
     * @param files its files
     * @param weightsFile the language model's weights, for {@code -m} (empty for speech models)
     * @param projectorFile the language model's multimodal projector, for {@code --mmproj}, when it has one
     * @param ramBytes the resident memory it needs while loaded with {@code contextTokens} of context (an estimate;
     *     each figure says how it was found in {@link ModelCatalog})
     * @param audioInput whether it can hear: whether the local runtime accepts audio for it
     * @param imageInput whether it can see images
     * @param contextTokens the context {@code llama-server} is started with ({@code 0} for speech models)
     * @param licence the licence its files are distributed under
     */
    public record ModelEntry(String id, String name, Kind kind, String source, List<CatalogFile> files,
            Optional<String> weightsFile, Optional<String> projectorFile, long ramBytes, boolean audioInput,
            boolean imageInput, int contextTokens, String licence) {

        public ModelEntry {
            requireId(id);
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(source, "source");
            files = List.copyOf(files);
            Objects.requireNonNull(weightsFile, "weightsFile");
            Objects.requireNonNull(projectorFile, "projectorFile");
            Objects.requireNonNull(licence, "licence");
            if (files.isEmpty() || ramBytes <= 0 || contextTokens < 0) {
                throw new IllegalArgumentException("a model has files, a memory need and a context: " + id);
            }
            if (files.stream().map(CatalogFile::fileName).distinct().count() != files.size()) {
                throw new IllegalArgumentException("a model's files have distinct names: " + id);
            }
            if ((kind == Kind.LANGUAGE) != weightsFile.isPresent() || (kind == Kind.LANGUAGE) != (contextTokens > 0)) {
                throw new IllegalArgumentException("a language model, and only one, has weights and a context: " + id);
            }
            List<CatalogFile> own = files;
            for (Optional<String> named : List.of(weightsFile, projectorFile)) {
                named.ifPresent(file -> {
                    if (own.stream().noneMatch(f -> f.fileName().equals(file))) {
                        throw new IllegalArgumentException("a model names only its own files: " + file);
                    }
                });
            }
        }

        /**
         * @param fileName one of its files' names
         * @return that file
         */
        public Optional<CatalogFile> file(String fileName) {
            return files.stream().filter(f -> f.fileName().equals(fileName)).findFirst();
        }

        /** @return the bytes all its files take to download */
        public long downloadBytes() {
            return files.stream().mapToLong(CatalogFile::sizeBytes).sum();
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // llama.cpp b11840
    // ------------------------------------------------------------------------------------------------------------

    private static final String LLAMA_URL = "https://github.com/ggml-org/llama.cpp/releases/download/" + LLAMA_RELEASE
            + "/llama-" + LLAMA_RELEASE + "-bin-";
    /** The tarballs unpack into this folder; the Windows zips unpack at their root. */
    private static final String LLAMA_TAR_ROOT = "llama-" + LLAMA_RELEASE;

    private static final List<RuntimeBuild> LLAMA_BUILDS = List.of(
            llama(Platform.Os.LINUX, Platform.Arch.X64, Accelerator.CPU, "ubuntu-x64.tar.gz",
                    22_423_573L, "5f6e72e772a1264df279d6b7a848570fdc00e5d968b72e7a917d19e07da96400"),
            llama(Platform.Os.LINUX, Platform.Arch.X64, Accelerator.VULKAN, "ubuntu-vulkan-x64.tar.gz",
                    35_065_592L, "f4dcde3cc4298a380865c3df07c70734f1025800d9a1916bb0143129f3858905"),
            llama(Platform.Os.LINUX, Platform.Arch.ARM64, Accelerator.CPU, "ubuntu-arm64.tar.gz",
                    18_123_932L, "7df930178fc4a97306839a0a004d81b8752787ca42170269f87871c52610d9d0"),
            llama(Platform.Os.WINDOWS, Platform.Arch.X64, Accelerator.CPU, "win-cpu-x64.zip",
                    24_156_518L, "f805935dec8a6f527bf3d587419865c1cf486ba6a430dc0381ca97aedf0da034"),
            llama(Platform.Os.WINDOWS, Platform.Arch.X64, Accelerator.VULKAN, "win-vulkan-x64.zip",
                    36_956_784L, "406c827d9cb6f968eafeabdfb6bca5a2c3c3a20722f6b8d4f0714fcba303a492"),
            llama(Platform.Os.WINDOWS, Platform.Arch.ARM64, Accelerator.CPU, "win-cpu-arm64.zip",
                    12_781_980L, "9bfdb90329cd190c8286e5e53ed74391f8455c7cf7a6370725817440dd7ff085"),
            llama(Platform.Os.MACOS, Platform.Arch.ARM64, Accelerator.METAL, "macos-arm64.tar.gz",
                    16_236_017L, "f24acd73f63f6c54b02dcee483c6d30d71b7b732e216c9215a932268e5c7d6f4"),
            llama(Platform.Os.MACOS, Platform.Arch.X64, Accelerator.CPU, "macos-x64.tar.gz",
                    11_968_728L, "7fa0ffca7a0966ab408779481ca6ddf4552ab51c606661dd9b43450db5fa2523"));

    private static RuntimeBuild llama(Platform.Os os, Platform.Arch arch, Accelerator accelerator, String asset,
            long size, String sha256) {
        Platform platform = new Platform(os, arch);
        String fileName = "llama-" + LLAMA_RELEASE + "-bin-" + asset;
        CatalogFile archive = new CatalogFile(fileName, URI.create(LLAMA_URL + asset), size, sha256, "MIT");
        boolean zip = asset.endsWith(".zip");
        String root = zip ? "" : LLAMA_TAR_ROOT;
        String server = (zip ? "" : root + "/") + platform.executable("llama-server");
        String id = "llama-" + LLAMA_RELEASE + "-" + platform.id() + "-" + accelerator.name().toLowerCase(Locale.ROOT);
        return new RuntimeBuild(id, "llama-server", LLAMA_RELEASE, platform, accelerator, List.of(archive),
                Map.of("llama-server", server), root);
    }

    // ------------------------------------------------------------------------------------------------------------
    // sherpa-onnx 2.0.0: two wheels per platform, the programs and the libraries they load
    // ------------------------------------------------------------------------------------------------------------

    private static final String PYPI = "https://files.pythonhosted.org/packages/";

    private static final List<RuntimeBuild> SHERPA_BUILDS = List.of(
            sherpa(Platform.Os.LINUX, Platform.Arch.X64, "manylinux2014_x86_64",
                    "90/bc/f67ff027913a844c96434227b478aa74b7d3e70046889ddc68f6b2072ba3", 18_939_875L,
                    "15ba6a19ab8f5e829c00773179196dcb21d9d0100627d4d4cb69a4853e978cef",
                    "ae/66/e234ca87aa77b6e834bafc61c772539120a5095bd38ad949957b9fbbe9ba", 10_519_032L,
                    "ba5945c53bb248151ce602cc32c3a7c7994b3093ff03bdb2488b0c16a3b8cbcc"),
            sherpa(Platform.Os.LINUX, Platform.Arch.ARM64, "manylinux2014_aarch64",
                    "6e/fd/1b9956eeb2f3fae299d94021832cbbe838c62374a3606bcf3446d77844d2", 17_613_735L,
                    "8d23fb8af0870d589156315829137411cf5ae65f5eb73d14c9878ab7689962a5",
                    "83/2b/0f2fea18f9551471b0e12e31a815a06dd20e1950b57ef68397dda8332225", 13_233_033L,
                    "f92b9da90e60f1a81c56c93088688d805a345d3a4cbde7357cf6184885499654"),
            sherpa(Platform.Os.WINDOWS, Platform.Arch.X64, "win_amd64",
                    "2b/e2/822ae886e348f4d0dabd9180d2170308d77cd88835b52edfdc2707520eff", 19_978_367L,
                    "91afb97582000fd7c555b7ca49153f1e2179c4cb42c31cc9230d5dc72f3a24a3",
                    "e4/5e/121c4def02a0d11a2a073345af3eb50c30109467505bc93bd8656bf8c922", 16_621_107L,
                    "dcb06b6427f841861376b24703fee3dba24723527b54d7429eeac6286f8567e9"),
            sherpa(Platform.Os.WINDOWS, Platform.Arch.ARM64, "win_arm64",
                    "db/c3/5973568492cb1d342b1551b51485cd2fca0113295e72f22595ffa6143cb1", 19_529_945L,
                    "ea0cc698ce7eaddc6e07d025b16b9a07cf40ff5636be9b18d5649ed498a1507f",
                    "30/99/c9c61c099e4551b0342e0f783b2d57632f24202ac168cbf10c578c0373db", 15_977_614L,
                    "5b937fb5d73b99e864300511d0571476a0f9f14399b10f7849108cbe7c80ffe8"),
            sherpa(Platform.Os.MACOS, Platform.Arch.ARM64, "macosx_11_0_arm64",
                    "27/09/65d415f999005b0cde391d0018e7fabd81252967a7072cdde3168df7042c", 12_281_899L,
                    "ad28bcdb0806b47fa5de4caa9d7ef32d75f3c271b235fd10b1fe0fc82f47c18c",
                    "cd/e4/033cd0a0493626bd3f482e60e5996f3bfa9bac023a12ffd05b93cf9223bc", 9_496_445L,
                    "4d7a153e38ee0d19e0948340b4d48f2d91981a6d065cec8f594ebecfd399a5bd"),
            sherpa(Platform.Os.MACOS, Platform.Arch.X64, "macosx_10_15_x86_64",
                    "1d/5f/c5b8cb8814eb7c1428a524cf79da7dbebf6840601276f147cc13e51ee65a", 13_469_492L,
                    "5430ac765bad682ad749c47bb32a11f91c270921afd313892752656a894f9109",
                    "db/b7/df8ee971bc61940d5246e3e4295c3160a89908fa62ae0bb4d098bdd862c9", 10_817_692L,
                    "391864e019d1ecc804abf41caa9950903d05044c856240f9124d9eb5ce9686d1"));

    private static RuntimeBuild sherpa(Platform.Os os, Platform.Arch arch, String wheelTag, String binPath,
            long binSize, String binSha, String corePath, long coreSize, String coreSha) {
        Platform platform = new Platform(os, arch);
        String binWheel = "sherpa_onnx_bin-" + SHERPA_VERSION + "-py3-none-" + wheelTag + ".whl";
        String coreWheel = "sherpa_onnx_core-" + SHERPA_VERSION + "-py3-none-" + wheelTag + ".whl";
        CatalogFile bin = new CatalogFile(binWheel, URI.create(PYPI + binPath + "/" + binWheel), binSize, binSha,
                "Apache-2.0");
        CatalogFile core = new CatalogFile(coreWheel, URI.create(PYPI + corePath + "/" + coreWheel), coreSize,
                coreSha, "Apache-2.0");
        String programs = sherpaProgramDirectory(os) + "/";
        Map<String, String> named = Map.of(
                "sherpa-onnx-offline-tts", programs + platform.executable("sherpa-onnx-offline-tts"),
                "sherpa-onnx-offline", programs + platform.executable("sherpa-onnx-offline"),
                "sherpa-onnx-keyword-spotter", programs + platform.executable("sherpa-onnx-keyword-spotter"),
                "sherpa-onnx-version", programs + platform.executable("sherpa-onnx-version"));
        // On Windows the libraries are put beside the programs (SherpaInstall), so that is where they are loaded from.
        String libraries = os == Platform.Os.WINDOWS ? sherpaProgramDirectory(os) : "sherpa_onnx/lib";
        return new RuntimeBuild("sherpa-onnx-" + SHERPA_VERSION + "-" + platform.id(), "sherpa-onnx", SHERPA_VERSION,
                platform, Accelerator.CPU, List.of(bin, core), named, libraries);
    }

    /**
     * Where the {@code sherpa-onnx-bin} wheel puts its programs inside an unpacked build: {@code data/bin} on Linux and
     * macOS, {@code data/Scripts} on Windows.
     *
     * @param os the operating system
     * @return the directory, relative to the build
     */
    public static String sherpaProgramDirectory(Platform.Os os) {
        return "sherpa_onnx_bin-" + SHERPA_VERSION + ".data/data/" + (os == Platform.Os.WINDOWS ? "Scripts" : "bin");
    }

    /**
     * Where the {@code sherpa-onnx-core} wheel puts the copy of its libraries that pip installs beside the programs
     * ({@code data/Scripts} on Windows, the same folder the bin wheel's programs go to). The core wheel also carries
     * the same libraries under {@code sherpa_onnx/lib} on every platform, where Linux and macOS load them from.
     *
     * <p>Unpacking a wheel is not installing it: pip merges both wheels' {@code .data/data/Scripts} into one folder,
     * and a plain unzip leaves them apart. On Windows that matters, because a program loads a DLL from its own folder
     * and from {@code System32} before anything on {@code PATH}, and Windows ML ships an {@code onnxruntime.dll} 1.17
     * in {@code System32}: a sherpa-onnx program whose own 1.28 is not beside it loads that one, asks it for API
     * version 28 and crashes (Issue #526). {@link SherpaInstall} does pip's merge.
     *
     * @param os the operating system
     * @return the directory, relative to the build
     */
    public static String sherpaCoreDataDirectory(Platform.Os os) {
        return "sherpa_onnx_core-" + SHERPA_VERSION + ".data/data/" + (os == Platform.Os.WINDOWS ? "Scripts" : "bin");
    }

    /** @return the {@code sherpa-onnx-core} wheel's record of every file it holds, with sizes and SHA-256 */
    public static String sherpaCoreRecord() {
        return "sherpa_onnx_core-" + SHERPA_VERSION + ".dist-info/RECORD";
    }

    // ------------------------------------------------------------------------------------------------------------
    // Models, each from a Hugging Face repository at a pinned commit
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Gemma 4 E2B, 4-bit, with its vision and audio projector. On the reference container (4 vCPU, no GPU,
     * {@code -c 8192}) it generated 27 tokens/s and read prompts at 131 tokens/s on 4 threads, and generated 16.6 to
     * 16.9 tokens/s and read 36 to 73 tokens/s on the frame-time guard's 2 threads; it transcribed a 3.5 s clip exactly
     * in 1.8 s.
     */
    public static final ModelEntry GEMMA_4_E2B;

    /** Gemma 4 E4B, 4-bit, with its vision and audio projector. */
    public static final ModelEntry GEMMA_4_E4B;

    /**
     * Gemma 4 12B, 4-bit K-quant, with its vision projector. Google's model card gives the 12B audio input, but
     * llama.cpp's multimodal support lists audio for Gemma 4 E2B and E4B only, so locally it does not hear.
     */
    public static final ModelEntry GEMMA_4_12B;

    /** Kokoro v1.0 multi-language voice for sherpa-onnx, with its American and British English lexicons. */
    public static final ModelEntry KOKORO;

    /** Moonshine base English speech recognizer, int8, for sherpa-onnx. */
    public static final ModelEntry MOONSHINE;

    /**
     * The k2-fsa English keyword-spotting zipformer (GigaSpeech, 3.3M parameters) that listens for the wake word
     * (Issue #522, ADR-0139). Its author, Wei Kang ({@code pkufool} of k2-fsa), publishes it on ModelScope and as
     * {@code sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2} in sherpa-onnx's {@code kws-models} GitHub
     * release. The release is a bzip2 tar, which {@link Archives} does not read, so the three model files and their
     * tokens are fetched one by one from ModelScope at a pinned commit; on 2026-10-24 each one's SHA-256 there matched
     * the same file inside the GitHub release archive (archive SHA-256 {@code f170013b...b6561a}). Only the int8
     * encoder and joiner and the float decoder are taken, which is the combination sherpa-onnx's own KWS examples run.
     */
    public static final ModelEntry KWS_GIGASPEECH;

    /**
     * E2B's resident memory, measured: {@code LlamaServerSupervisor} running b11840 with {@code -c 8192 -t 2} on the
     * reference container held 5,020,868 kB resident (VmHWM) after two completions, 4.79 GiB: its two files (3.17 GiB,
     * mapped and read in) and 1.62 GiB of context, compute buffers and runtime. Rounded up to 5 GiB.
     */
    static final long GEMMA_E2B_RAM_BYTES = 5 * GIB;

    static {
        String e2b = "ggml-org/gemma-4-E2B-it-GGUF";
        String e2bCommit = "6938c58e698502037401a5f19f6905f2fb2f7dee";
        GEMMA_4_E2B = language("gemma-4-e2b", "Gemma 4 E2B (4-bit)", e2b, e2bCommit,
                hf(e2b, e2bCommit, "gemma-4-E2B-it-Q4_0.gguf", 2_841_481_184L,
                        "8e30dff3ac4c8434c49a7036fa15564bdbb6044e42bf04550bf1a096ad7e6a52", "Apache-2.0"),
                hf(e2b, e2bCommit, "mmproj-gemma-4-E2B-it-Q8_0.gguf", 557_368_064L,
                        "9406f99c16d68cda4f1f0552192dcc99021ea1fc6d2fd50b1dc3ccf30d04b292", "Apache-2.0"),
                GEMMA_E2B_RAM_BYTES, true);

        String e4b = "ggml-org/gemma-4-E4B-it-GGUF";
        String e4bCommit = "a69f018d7678a2b9f5e705f8903d6fb29b9b25dc";
        // Estimated, not run here: its files (4.80 GiB) plus E2B's measured 1.62 GiB beyond its weights, scaled by 1.5
        // for E4B's larger layers (2.43 GiB): 7.23 GiB, rounded up to 7.25. The projector counted in its files is no
        // longer loaded (LocalRuntimeService), so this errs high.
        GEMMA_4_E4B = language("gemma-4-e4b", "Gemma 4 E4B (4-bit)", e4b, e4bCommit,
                hf(e4b, e4bCommit, "gemma-4-E4B-it-Q4_0.gguf", 4_590_807_392L,
                        "a555b900214b477d8880e7832e0b8925e139b0159640036b09fe472b6f2097f2", "Apache-2.0"),
                hf(e4b, e4bCommit, "mmproj-gemma-4-E4B-it-Q8_0.gguf", 559_874_816L,
                        "197f49a93027f9843772bd24a6a9e0be2a32a788de5a3def330e9c585d86edd1", "Apache-2.0"),
                29 * GIB / 4, true);

        String g12 = "unsloth/gemma-4-12b-it-GGUF";
        String g12Commit = "fc034cfff751157913579611efad8462ac1be606";
        // Estimated, not run here: its files (6.80 GiB) plus E2B's measured 1.62 GiB beyond its weights, scaled by 2.5
        // for the dense 12B's larger layers (4.06 GiB): 10.85 GiB, rounded up to 11.
        GEMMA_4_12B = language("gemma-4-12b", "Gemma 4 12B (4-bit)", g12, g12Commit,
                hf(g12, g12Commit, "gemma-4-12b-it-Q4_K_M.gguf", 7_121_861_440L,
                        "0a270ec9fe6b34f4a0d33992b6135117b484ebc4766ab76b51d4ae8c457e4c42", "Apache-2.0"),
                hf(g12, g12Commit, "mmproj-F16.gguf", 175_115_840L,
                        "91f086971e56d7a7d8d39e271873fccdb49541bd259d6e02c401a4f1cb7a219e", "Apache-2.0"),
                11 * GIB, false);

        String kokoro = "csukuangfj/kokoro-multi-lang-v1_0";
        String kokoroCommit = "f7b96bb6bef5c5da4d3aa4f4e0498fbbf62dc78b";
        // Peak resident memory measured at 547 MiB speaking one sentence on 2 threads (sherpa-onnx 2.0.0, Linux x64).
        KOKORO = new ModelEntry("kokoro-multi-lang-v1_0", "Kokoro v1.0 voice", Kind.SPEECH_SYNTHESIS,
                source(kokoro, kokoroCommit), List.of(
                        hf(kokoro, kokoroCommit, "model.onnx", 325_560_556L,
                                "b40f62b166ac8164b0627ef48a0b358eda0985e272fb03ef5252e7206305da11", "Apache-2.0"),
                        hf(kokoro, kokoroCommit, "voices.bin", 28_200_960L,
                                "1c5a5b983d3d50d8586d437a51f3faa2da7919ce76a013c081e65671a3447c29", "Apache-2.0"),
                        hf(kokoro, kokoroCommit, "tokens.txt", 687L,
                                "6ebb6bb288f20f3ae8d004d3c2ca27697da27c037d75e81a60e2a6a663f95425", "Apache-2.0"),
                        hf(kokoro, kokoroCommit, "lexicon-us-en.txt", 5_956_885L,
                                "7daaab53a181be9885b853a8582bf1838186317e5dadacbcef9c426d6fa0da14", "Apache-2.0"),
                        hf(kokoro, kokoroCommit, "lexicon-gb-en.txt", 6_366_635L,
                                "c4cbb37316f62210dff52718a7afcaae24f50c032cc75ab47ae67b831d1049e7", "Apache-2.0"),
                        hf(kokoro, kokoroCommit, "LICENSE", 11_358L,
                                "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30", "Apache-2.0")),
                Optional.empty(), Optional.empty(), 640 * MIB, false, false, 0, "Apache-2.0");

        String moonshine = "csukuangfj/sherpa-onnx-moonshine-base-en-int8";
        String moonshineCommit = "052b0798ad1bf046a140fdd4efcd9426530fa3f5";
        // Peak resident memory measured at 364 MiB transcribing a 3.5 s clip on 2 threads (sherpa-onnx 2.0.0).
        MOONSHINE = new ModelEntry("moonshine-base-en-int8", "Moonshine base (English)", Kind.SPEECH_RECOGNITION,
                source(moonshine, moonshineCommit), List.of(
                        hf(moonshine, moonshineCommit, "preprocess.onnx", 14_077_290L,
                                "ffa630d395c5ccf76f5d4954be5b882df76aaf6491519ec01fd82ea7a3819fb2", "MIT"),
                        hf(moonshine, moonshineCommit, "encode.int8.onnx", 50_311_494L,
                                "7e38770f776f2e5583a53b052936005df2ba5c833d7e09c2a5fd796b94bf73e2", "MIT"),
                        hf(moonshine, moonshineCommit, "uncached_decode.int8.onnx", 122_120_451L,
                                "c01f4b35093bcac20d352d23a75a539e772964579f9d024a90e5e6f09cae9987", "MIT"),
                        hf(moonshine, moonshineCommit, "cached_decode.int8.onnx", 99_983_837L,
                                "2db74e51cedf64a8b1be3c8192e0bb5e4923af0e90bd9e87f8e8771873f8ea03", "MIT"),
                        hf(moonshine, moonshineCommit, "tokens.txt", 436_688L,
                                "1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea", "MIT"),
                        hf(moonshine, moonshineCommit, "LICENSE", 1_071L,
                                "29f60769d1779eb7e196d96b8d2dd471d0263cf8200c79e55c0c00183971ee1b", "MIT")),
                Optional.empty(), Optional.empty(), 448 * MIB, false, false, 0, "MIT");

        String kws = "pkufool/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01";
        String kwsCommit = "1fbfe6c5d370fa6c8d3b85b227133c1e16b19ff9";
        // Peak resident memory measured at 52 MiB spotting a 3 s clip on 1 thread (sherpa-onnx 2.0.0, Linux x64, about
        // 1.0 s of processor time a run, nearly all of it the model's load); rounded up to 64.
        KWS_GIGASPEECH = new ModelEntry("kws-zipformer-gigaspeech-3.3m", "Wake word (KWS zipformer, English)",
                Kind.KEYWORD_SPOTTING, "modelscope.cn/" + kws + "@" + kwsCommit, List.of(
                        modelScope(kws, kwsCommit, "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx", 4_807_159L,
                                "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678", "Apache-2.0"),
                        modelScope(kws, kwsCommit, "decoder-epoch-12-avg-2-chunk-16-left-64.onnx", 1_063_189L,
                                "f61ebd3eed3773a44d088d53dfae92dbb6aec4839f4dcaee2d402414741663a3", "Apache-2.0"),
                        modelScope(kws, kwsCommit, "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx", 163_380L,
                                "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c", "Apache-2.0"),
                        modelScope(kws, kwsCommit, "tokens.txt", 5_006L,
                                "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53", "Apache-2.0")),
                Optional.empty(), Optional.empty(), 64 * MIB, false, false, 0, "Apache-2.0");
    }

    private static final List<ModelEntry> MODELS = List.of(GEMMA_4_E2B, GEMMA_4_E4B, GEMMA_4_12B, KOKORO, MOONSHINE,
            KWS_GIGASPEECH);

    private static ModelEntry language(String id, String name, String repo, String commit, CatalogFile weights,
            CatalogFile projector, long ramBytes, boolean audio) {
        return new ModelEntry(id, name, Kind.LANGUAGE, source(repo, commit), List.of(weights, projector),
                Optional.of(weights.fileName()), Optional.of(projector.fileName()), ramBytes, audio, true, 8_192,
                "Apache-2.0");
    }

    private static String source(String repo, String commit) {
        return "huggingface.co/" + repo + "@" + commit;
    }

    private static CatalogFile hf(String repo, String commit, String file, long size, String sha256, String licence) {
        return new CatalogFile(file, URI.create("https://huggingface.co/" + repo + "/resolve/" + commit + "/" + file),
                size, sha256, licence);
    }

    private static CatalogFile modelScope(String repo, String commit, String file, long size, String sha256,
            String licence) {
        return new CatalogFile(file, URI.create("https://www.modelscope.cn/models/" + repo + "/resolve/" + commit + "/"
                + file), size, sha256, licence);
    }

    private static void requireId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("an id is lower-case letters, digits, dots, dashes: " + id);
        }
    }

    private static void requireRelative(String path) {
        if (!RELATIVE_PATH.matcher(path).matches() || List.of(path.split("/")).contains("..")) {
            throw new IllegalArgumentException("a path inside a build is relative and stays inside: " + path);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Lookup
    // ------------------------------------------------------------------------------------------------------------

    /** @return every {@code llama-server} build */
    public static List<RuntimeBuild> llamaBuilds() {
        return LLAMA_BUILDS;
    }

    /**
     * @param platform a platform
     * @return the {@code llama-server} builds for it, the processor-only one first
     */
    public static List<RuntimeBuild> llamaBuilds(Platform platform) {
        List<RuntimeBuild> builds = new ArrayList<>();
        for (RuntimeBuild build : LLAMA_BUILDS) {
            if (build.platform().equals(platform)) {
                builds.add(build);
            }
        }
        builds.sort((a, b) -> Boolean.compare(a.accelerator() != Accelerator.CPU, b.accelerator() != Accelerator.CPU));
        return List.copyOf(builds);
    }

    /**
     * @param platform a platform
     * @param accelerator how the build runs the model
     * @return that build, when one is published
     */
    public static Optional<RuntimeBuild> llamaBuild(Platform platform, Accelerator accelerator) {
        return LLAMA_BUILDS.stream().filter(b -> b.platform().equals(platform) && b.accelerator() == accelerator)
                .findFirst();
    }

    /** @return every sherpa-onnx build */
    public static List<RuntimeBuild> sherpaBuilds() {
        return SHERPA_BUILDS;
    }

    /**
     * @param platform a platform
     * @return its sherpa-onnx build
     */
    public static Optional<RuntimeBuild> sherpaBuild(Platform platform) {
        return SHERPA_BUILDS.stream().filter(b -> b.platform().equals(platform)).findFirst();
    }

    /** @return every model */
    public static List<ModelEntry> models() {
        return MODELS;
    }

    /** @return the language models, smallest first */
    public static List<ModelEntry> languageModels() {
        return List.of(GEMMA_4_E2B, GEMMA_4_E4B, GEMMA_4_12B);
    }

    /**
     * @param id a model's id
     * @return that model
     */
    public static Optional<ModelEntry> model(String id) {
        return MODELS.stream().filter(m -> m.id().equals(id)).findFirst();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Recommendation
    // ------------------------------------------------------------------------------------------------------------

    /**
     * What the game and the desktop are assumed to keep for themselves, beyond the game's own maximum heap: the game's
     * native memory (textures, chunk meshes, the JVM itself) and the operating system with the programs a player keeps
     * open beside a game (a browser, a voice chat). A model planned into this memory would make the machine swap, and a
     * swapping machine drops frames far worse than a slow reply.
     */
    static final long GAME_NATIVE_RESERVE = 2 * GIB;

    /** See {@link #GAME_NATIVE_RESERVE}. */
    static final long DESKTOP_RESERVE = 4 * GIB;

    /** The heap assumed when the game's own maximum heap reads lower than any modded game actually runs with. */
    static final long MIN_GAME_HEAP = 4 * GIB;

    /** Kept free beyond a model's own need, for the page cache it reads its weights through and for growth. */
    static final long MODEL_MARGIN = 1 * GIB;

    /**
     * Below four logical processors the frame-time guard leaves {@code llama-server} at most one thread, and a Lumen
     * turn's prompt (the system prompt and the tool catalog, about two thousand tokens) would then take most of a
     * minute to read even on E2B, which read prompts at 36 to 73 tokens a second on two threads of the reference
     * container.
     */
    static final int MIN_CORES = 4;

    /**
     * E4B computes about twice E2B's effective parameters per token (4.5 billion against 2.3 billion, by Google's model
     * card), so on the processor alone it wants more threads to answer as quickly.
     */
    static final int E4B_MIN_CORES = 6;

    /**
     * 12B on Apple silicon, whose GPU computes from unified memory, needs this much memory in total; elsewhere it is
     * recommended only when a discrete GPU holds every layer ({@link #GEMMA_12B_GPU_BYTES}).
     */
    static final long G12_MIN_UNIFIED_MEMORY = 32 * GIB;

    /**
     * What Gemma 4 E2B holds on a GPU with every layer there, measured: b11840's Vulkan build on an RTX 4070 Laptop GPU
     * with {@code -c 8192} and no projector projected 1,605 MiB (1,434 MiB of weights, 60 MiB of cache, 110 MiB of
     * compute buffers) and {@code nvidia-smi} saw 1,614 MiB more in use. Its per-layer embeddings stay in main memory.
     */
    static final long GEMMA_E2B_GPU_BYTES = 1_605 * MIB;

    /**
     * Gemma 4 E4B's, measured the same way: 3,150 MiB (2,851 of weights, 168 of cache, 131 of compute buffers), and
     * 3,166 MiB more in use by {@code nvidia-smi}. Its projector would add 738 MiB, which is why none is loaded.
     */
    static final long GEMMA_E4B_GPU_BYTES = 3_150 * MIB;

    /**
     * Gemma 4 12B's, estimated, not run here (its 7.1 GB download did not fit the measuring machine's free disk): its
     * whole weights file (6,792 MiB), as a dense model keeps no per-layer embeddings off the GPU, plus E4B's measured
     * cache and compute buffers (299 MiB) scaled by 2.5 for its larger layers: about 7,550 MiB.
     */
    static final long GEMMA_12B_GPU_BYTES = 7_550 * MIB;

    /**
     * Left free on a GPU: llama.cpp b11840's own {@code --fit-target} default (1,024 MiB, from its {@code --help}),
     * which is the margin its fitting step keeps when it decides how many layers a GPU takes.
     */
    static final long GPU_MARGIN = 1_024 * MIB;

    /**
     * The least GPU memory a partial offload is planned with: the smallest one measured. Ten of E4B's 43 layers on the
     * RTX 4070 Laptop GPU (1,323 MiB more in use by {@code nvidia-smi}) read a 2,152-token prompt at 624 to 783
     * tokens/s against the processor build's 111 (16 threads of a Ryzen 7 8845HS, 14 used), and wrote at 9 to 13.5
     * tokens/s against its 11 to 13; half the layers read at 846 and wrote at 17.6. Below this, the processor build.
     */
    static final long MIN_PARTIAL_GPU_BYTES = 1_323 * MIB;

    /**
     * An adapter whose kind is unknown is treated as discrete from this much memory of its own: integrated graphics
     * reserve less of main memory than this by default.
     */
    static final long UNKNOWN_KIND_DISCRETE_MEMORY = 4 * GIB;

    /**
     * @param model a language model
     * @return what it holds on a GPU with every layer there, at its context, without its projector
     */
    public static long gpuBytes(ModelEntry model) {
        return switch (model.id()) {
            case "gemma-4-e2b" -> GEMMA_E2B_GPU_BYTES;
            case "gemma-4-e4b" -> GEMMA_E4B_GPU_BYTES;
            case "gemma-4-12b" -> GEMMA_12B_GPU_BYTES;
            default -> throw new IllegalArgumentException("not a language model: " + model.id());
        };
    }

    /**
     * Recommends a language model tier, a {@code llama-server} build and the GPU it runs on, or advises against local
     * inference. It is advice: the player may choose any tier, backend or device, or a cloud provider, whatever this
     * says. The rules:
     * <ol>
     *   <li>headroom is total memory less the game's maximum heap (taken as at least 4 GiB), its native memory and the
     *       desktop's reserve; a tier fits when the headroom covers its {@link ModelEntry#ramBytes()} plus 1 GiB;</li>
     *   <li>the GPU is chosen by {@link #chooseGpu}: a discrete GPU Vulkan exposes, the one with the most memory to
     *       spare, regardless of which adapter draws the game; an AMD integrated GPU only when no discrete GPU can
     *       take the model; Apple silicon through Metal;</li>
     *   <li>on a discrete GPU a tier runs with every layer there when {@link #gpuBytes} plus llama.cpp's 1 GiB margin
     *       fits in its free memory (its total when free is unknown), and partly there when at least
     *       {@link #MIN_PARTIAL_GPU_BYTES} does;</li>
     *   <li>12B needs every layer on a discrete GPU, or Apple silicon with 32 GiB; E4B needs six logical processors or
     *       a GPU carrying at least part of it; anything needs four logical processors.</li>
     * </ol>
     * Free disk and memory free right now only add notes: both change while the game runs.
     *
     * @param hardware what the machine has
     * @return the recommendation and why
     */
    public static Recommendation recommend(HardwareProfile hardware) {
        List<String> reasons = new ArrayList<>();
        int threads = LlamaServerSupervisor.defaultThreads(hardware.logicalCores());
        if (hardware.platform().isEmpty()) {
            reasons.add("llama.cpp " + LLAMA_RELEASE + " publishes no build for this operating system and processor;"
                    + " a cloud provider still works.");
            return new Recommendation(Recommendation.Verdict.NO_BUILD_FOR_PLATFORM, Optional.empty(),
                    Optional.empty(), threads, reasons);
        }
        Platform platform = hardware.platform().get();
        // An adapter the scan has not described yet still has the kind its vendor and name make certain.
        hardware = hardware.withGpus(GpuProbe.classify(hardware.gpus()), hardware.scan());
        GpuChoice choice = chooseGpu(hardware);
        RuntimeBuild cpuBuild = llamaBuild(platform, Accelerator.CPU).orElse(null);
        if (!hardware.scan().complete() && platform.os() != Platform.Os.MACOS) {
            reasons.add("The graphics adapters are still being scanned; this advice may change when the scan"
                    + " finishes.");
        }
        if (hardware.totalMemoryBytes().isEmpty()) {
            reasons.add("The machine's memory size could not be read, so no model can be recommended with confidence.");
            return notAdvised(choice, cpuBuild, threads, reasons);
        }
        long total = hardware.totalMemoryBytes().getAsLong();
        long heap = Math.max(hardware.gameMaxHeapBytes(), MIN_GAME_HEAP);
        long headroom = total - heap - GAME_NATIVE_RESERVE - DESKTOP_RESERVE;
        reasons.add("Of " + HardwareProfile.gib(total) + " of memory, the game (" + HardwareProfile.gib(heap)
                + " heap and " + HardwareProfile.gib(GAME_NATIVE_RESERVE) + " native) and the desktop ("
                + HardwareProfile.gib(DESKTOP_RESERVE) + ") are assumed to keep "
                + HardwareProfile.gib(total - Math.max(headroom, 0)) + ", leaving "
                + HardwareProfile.gib(Math.max(headroom, 0)) + " for a model.");
        if (hardware.logicalCores() < MIN_CORES) {
            reasons.add(hardware.logicalCores() + " logical processors leave " + threads + " for the model after the"
                    + " game's share; a reply would take most of a minute. A cloud provider is advised.");
            return notAdvised(choice, cpuBuild, threads, reasons);
        }
        ModelEntry chosen = null;
        Optional<Recommendation.Offload> g12 = choice.offload(GEMMA_4_12B);
        Optional<Recommendation.Offload> e4b = choice.offload(GEMMA_4_E4B);
        boolean g12Carried = choice.unified() ? total >= G12_MIN_UNIFIED_MEMORY
                : choice.discrete() && g12.equals(Optional.of(Recommendation.Offload.ALL));
        if (fits(GEMMA_4_12B, headroom) && g12Carried) {
            chosen = GEMMA_4_12B;
            reasons.add(choice.unified() ? "12B fits beside the game, in this Mac's unified memory."
                    : "12B fits beside the game, and the GPU holds every layer of it (its GPU need is estimated).");
        } else if (fits(GEMMA_4_E4B, headroom) && (hardware.logicalCores() >= E4B_MIN_CORES || e4b.isPresent())) {
            chosen = GEMMA_4_E4B;
            reasons.add("E4B fits beside the game" + (fits(GEMMA_4_12B, headroom) ? "; 12B would fit in memory too,"
                    + " but " + g12Shortfall(choice, total) + "." : "."));
        } else if (fits(GEMMA_4_E2B, headroom)) {
            chosen = GEMMA_4_E2B;
            reasons.add("E2B fits beside the game" + (fits(GEMMA_4_E4B, headroom)
                    ? "; E4B would fit too, but " + hardware.logicalCores() + " logical processors would make it slow."
                    : "."));
        }
        if (chosen == null) {
            reasons.add("Even E2B needs " + HardwareProfile.gib(GEMMA_4_E2B.ramBytes() + MODEL_MARGIN)
                    + " beside the game, so local inference is not advised; a cloud provider is.");
            return notAdvised(choice, cpuBuild, threads, reasons);
        }
        Optional<Recommendation.GpuPlan> plan = choice.plan(chosen);
        RuntimeBuild build = plan.isPresent() ? choice.build().orElseThrow()
                : Optional.ofNullable(cpuBuild).or(() -> llamaBuilds(platform).stream().findFirst()).orElseThrow();
        reasons.addAll(choice.buildReasons(plan));
        OptionalLong available = hardware.availableMemoryBytes();
        if (available.isPresent() && available.getAsLong() < chosen.ramBytes()) {
            reasons.add("Only " + HardwareProfile.gib(available.getAsLong()) + " is free right now; close other"
                    + " programs before starting the model.");
        }
        long download = chosen.file(chosen.weightsFile().orElseThrow()).map(CatalogFile::sizeBytes).orElse(0L)
                + build.downloadBytes();
        OptionalLong disk = hardware.freeDiskBytes();
        if (disk.isPresent() && disk.getAsLong() < download + MODEL_MARGIN) {
            reasons.add("The download needs " + HardwareProfile.gib(download) + " and the disk has "
                    + HardwareProfile.gib(disk.getAsLong()) + " free.");
        }
        return new Recommendation(Recommendation.Verdict.RECOMMENDED, Optional.of(chosen), Optional.of(build),
                threads, reasons, plan, choice.verdicts(plan));
    }

    /**
     * Advises against local inference, but keeps the GPU: a player who tries a model anyway is helped most by the GPU
     * that would carry it, so the smallest tier's plan on the chosen GPU (and its build) stays in the advice. Without
     * this, an 8 GiB Mac would run its Metal build on the processor.
     */
    private static Recommendation notAdvised(GpuChoice choice, RuntimeBuild cpuBuild, int threads,
            List<String> reasons) {
        Optional<Recommendation.GpuPlan> plan = choice.plan(GEMMA_4_E2B);
        Optional<RuntimeBuild> build = plan.isPresent() ? choice.build() : Optional.ofNullable(cpuBuild)
                .or(choice::build)
                .or(() -> llamaBuilds(choice.hardware().platform().orElseThrow()).stream().findFirst());
        List<String> all = new ArrayList<>(reasons);
        if (plan.isPresent()) {
            for (String line : choice.buildReasons(plan)) {
                all.add("If you try E2B anyway, " + Character.toLowerCase(line.charAt(0)) + line.substring(1));
            }
        }
        return new Recommendation(Recommendation.Verdict.NOT_ADVISED, Optional.empty(), build, threads, all, plan,
                choice.verdicts(plan));
    }

    private static boolean fits(ModelEntry model, long headroom) {
        return headroom >= model.ramBytes() + MODEL_MARGIN;
    }

    private static String g12Shortfall(GpuChoice choice, long total) {
        if (choice.unified()) {
            return "on Apple silicon it wants " + HardwareProfile.gib(G12_MIN_UNIFIED_MEMORY) + " of memory and this"
                    + " Mac has " + HardwareProfile.gib(total);
        }
        if (choice.gpu().isPresent() && choice.discrete()) {
            return "it needs about " + HardwareProfile.gib(GEMMA_12B_GPU_BYTES + GPU_MARGIN) + " of GPU memory to"
                    + " hold every layer and the " + choice.gpu().get().name() + " has "
                    + (choice.available().isPresent() ? HardwareProfile.gib(choice.available().getAsLong())
                            : "an unknown amount") + " to give";
        }
        return "without a discrete GPU to hold every layer of it, it would answer slowly";
    }

    /**
     * Picks the GPU a model runs on, and says for every adapter why it is or is not used:
     * <ul>
     *   <li>macOS on Apple silicon: its GPU, through the Metal build;</li>
     *   <li>macOS on Intel, and Windows and Linux on ARM: none, because Lumen's catalog pins only a processor build
     *       of b11840 there;</li>
     *   <li>Windows and Linux on x64: a discrete GPU Vulkan exposes, the one with the most memory to give (free memory
     *       when a tool reports it), whichever adapter draws the game; when no discrete GPU can take the model, an AMD
     *       integrated GPU. On the one measured (a Radeon 780M, {@code AMD Radeon(TM) Graphics}, in a Ryzen 7 8845HS,
     *       b11840, a 2,152-token prompt, two runs each on 2026-10-24) it read the prompt 4.4 to 4.7 times and wrote
     *       1.45 to 1.6 times as fast as the processor build on E4B (502 to 521 against 111 to 113 tokens/s, and 17.5
     *       to 17.6 against 11 to 12.1), and 4.6 and 1.45 times as fast on E2B (964 against 208, and 36.4 against
     *       25.1). Intel's integrated graphics were not measured, so the processor is planned and the override can
     *       try them.</li>
     * </ul>
     *
     * @param hardware the machine
     * @return the choice
     */
    static GpuChoice chooseGpu(HardwareProfile hardware) {
        Platform platform = hardware.platform().orElseThrow();
        List<HardwareProfile.Gpu> gpus = hardware.gpus();
        if (platform.os() == Platform.Os.MACOS) {
            Optional<RuntimeBuild> metal = llamaBuild(platform, Accelerator.METAL);
            Optional<HardwareProfile.Gpu> apple = gpus.stream().filter(HardwareProfile.Gpu::unifiedMemory).findFirst();
            if (metal.isPresent() && apple.isPresent()) {
                return new GpuChoice(hardware, apple, metal, OptionalLong.empty(), Map.of(apple.get(),
                        "Metal, all layers on the GPU, which computes from unified memory."));
            }
            return GpuChoice.none(hardware, unusedEverywhere(gpus, "not used: Lumen's catalog has only a processor"
                    + " build of llama.cpp " + LLAMA_RELEASE + " for macOS on Intel."));
        }
        Optional<RuntimeBuild> vulkan = llamaBuild(platform, Accelerator.VULKAN);
        if (vulkan.isEmpty()) {
            return GpuChoice.none(hardware, unusedEverywhere(gpus, "not used: Lumen's catalog has no GPU build of"
                    + " llama.cpp " + LLAMA_RELEASE + " for " + platform.id() + "."));
        }
        Map<HardwareProfile.Gpu, String> why = new java.util.LinkedHashMap<>();
        HardwareProfile.Gpu best = null;
        long bestAvailable = Long.MIN_VALUE;
        for (HardwareProfile.Gpu gpu : gpus) {
            if (gpu.vulkan() == HardwareProfile.VulkanSupport.NOT_EXPOSED) {
                why.put(gpu, "not used: Vulkan does not expose it, so the Vulkan build cannot reach it.");
                continue;
            }
            if (!discrete(gpu)) {
                continue;
            }
            OptionalLong available = available(gpu);
            if (available.isPresent() && available.getAsLong() < MIN_PARTIAL_GPU_BYTES) {
                why.put(gpu, "not used: " + room(gpu, available.getAsLong()) + ", less than the "
                        + HardwareProfile.gib(MIN_PARTIAL_GPU_BYTES) + " the smallest measured partial offload used.");
                continue;
            }
            long rank = available.orElse(MIN_PARTIAL_GPU_BYTES);
            if (best == null || rank > bestAvailable) {
                best = gpu;
                bestAvailable = rank;
            }
        }
        if (best != null) {
            for (HardwareProfile.Gpu gpu : gpus) {
                if (gpu != best && !why.containsKey(gpu)) {
                    String other = (gpu.name().equals(best.name()) ? "another " : "the ") + best.name();
                    why.put(gpu, discrete(gpu) ? "not used: " + other + " has more memory to give."
                            : gpu.kind() == HardwareProfile.GpuKind.INTEGRATED
                                    ? "not used: integrated, it shares system memory, and " + other + " is faster."
                                    : "not used: its kind could not be read, and " + other + " is a discrete GPU.");
                }
            }
            return new GpuChoice(hardware, Optional.of(best), vulkan, available(best), why);
        }
        HardwareProfile.Gpu integrated = null;
        for (HardwareProfile.Gpu gpu : gpus) {
            if (why.containsKey(gpu)) {
                continue;
            }
            if (gpu.kind() == HardwareProfile.GpuKind.INTEGRATED && gpu.vendor() == HardwareProfile.GpuVendor.AMD
                    && integrated == null) {
                integrated = gpu;
            } else if (gpu.kind() == HardwareProfile.GpuKind.INTEGRATED) {
                why.put(gpu, gpu.vendor() == HardwareProfile.GpuVendor.INTEL
                        ? "not used: Intel integrated graphics were not measured against the processor; choose Vulkan"
                                + " in the override to try it."
                        : "not used: integrated graphics of this make were not measured against the processor.");
            } else if (gpu.memoryBytes().isPresent()) {
                why.put(gpu, "not used: whether it is discrete or integrated could not be read, and its "
                        + HardwareProfile.gib(gpu.memoryBytes().getAsLong()) + " of memory is less than the "
                        + HardwareProfile.gib(UNKNOWN_KIND_DISCRETE_MEMORY) + " from which an adapter of unknown kind"
                        + " is taken as discrete.");
            } else {
                why.put(gpu, "not used: neither its kind nor its memory could be read.");
            }
        }
        if (integrated != null) {
            return new GpuChoice(hardware, Optional.of(integrated), vulkan, OptionalLong.empty(), why);
        }
        return GpuChoice.none(hardware, why);
    }

    private static Map<HardwareProfile.Gpu, String> unusedEverywhere(List<HardwareProfile.Gpu> gpus, String reason) {
        Map<HardwareProfile.Gpu, String> why = new java.util.LinkedHashMap<>();
        gpus.forEach(gpu -> why.put(gpu, reason));
        return why;
    }

    private static boolean discrete(HardwareProfile.Gpu gpu) {
        return gpu.kind() == HardwareProfile.GpuKind.DISCRETE || gpu.kind() == HardwareProfile.GpuKind.UNKNOWN
                && gpu.memoryBytes().orElse(0L) >= UNKNOWN_KIND_DISCRETE_MEMORY;
    }

    /**
     * @param gpu a discrete GPU
     * @param available what {@link #available} gave for it
     * @return how much of its memory that is, worded by whether its free memory was read
     */
    private static String room(HardwareProfile.Gpu gpu, long available) {
        String amount = HardwareProfile.gib(Math.max(available, 0));
        return gpu.freeMemoryBytes().isPresent() ? amount + " of its memory is free beyond llama.cpp's 1 GiB margin"
                : amount + " of its " + HardwareProfile.gib(gpu.memoryBytes().orElse(0L)) + " is left after"
                        + " llama.cpp's 1 GiB margin (its free memory could not be read)";
    }

    /** @return a discrete GPU's memory a model may use: free (or total) less llama.cpp's margin */
    private static OptionalLong available(HardwareProfile.Gpu gpu) {
        OptionalLong basis = gpu.freeMemoryBytes().isPresent() ? gpu.freeMemoryBytes() : gpu.memoryBytes();
        return basis.isPresent() ? OptionalLong.of(basis.getAsLong() - GPU_MARGIN) : OptionalLong.empty();
    }

    /**
     * The GPU a recommendation would use, and what it decided for every adapter.
     *
     * @param hardware the machine
     * @param gpu the chosen adapter, empty for the processor
     * @param build the build that runs on it
     * @param available its memory a model may use (discrete GPUs only)
     * @param why the reason each adapter that is not chosen is not used
     */
    record GpuChoice(HardwareProfile hardware, Optional<HardwareProfile.Gpu> gpu, Optional<RuntimeBuild> build,
            OptionalLong available, Map<HardwareProfile.Gpu, String> why) {

        static GpuChoice none(HardwareProfile hardware, Map<HardwareProfile.Gpu, String> why) {
            return new GpuChoice(hardware, Optional.empty(), Optional.empty(), OptionalLong.empty(), why);
        }

        boolean unified() {
            return gpu.map(HardwareProfile.Gpu::unifiedMemory).orElse(false);
        }

        boolean discrete() {
            return gpu.map(ModelCatalog::discrete).orElse(false);
        }

        /**
         * @param model a tier
         * @return how much of it the chosen GPU holds, empty when it holds none (or there is no GPU)
         */
        Optional<Recommendation.Offload> offload(ModelEntry model) {
            if (gpu.isEmpty()) {
                return Optional.empty();
            }
            if (!discrete()) {
                // Integrated and unified GPUs compute from main memory, which the tier's own memory rule has sized.
                return Optional.of(Recommendation.Offload.ALL);
            }
            if (available.isEmpty()) {
                // Neither its free nor its total memory could be read: llama.cpp fits what is free when it starts.
                return Optional.of(Recommendation.Offload.PARTIAL);
            }
            if (gpuBytes(model) <= available.getAsLong()) {
                return Optional.of(Recommendation.Offload.ALL);
            }
            return Optional.of(Recommendation.Offload.PARTIAL);
        }

        Optional<Recommendation.GpuPlan> plan(ModelEntry model) {
            return offload(model).map(offload -> new Recommendation.GpuPlan(gpu.orElseThrow(), offload,
                    gpuBytes(model), discrete() ? available : OptionalLong.empty()));
        }

        List<String> buildReasons(Optional<Recommendation.GpuPlan> plan) {
            List<String> lines = new ArrayList<>();
            if (plan.isEmpty()) {
                lines.add("The processor build runs the model; " + (hardware.gpus().isEmpty()
                        ? "no GPU could be read." : "no GPU found here is used (see each adapter below)."));
                return lines;
            }
            Recommendation.GpuPlan p = plan.get();
            String name = p.gpu().name();
            if (p.gpu().unifiedMemory()) {
                lines.add("The macOS arm64 build runs every layer on the GPU through Metal.");
            } else if (!discrete()) {
                lines.add("The Vulkan build runs every layer on the " + name + ", which is integrated: the model's"
                        + " memory comes out of system memory, and it shares the GPU with the game, so if frames"
                        + " suffer, choose the processor.");
            } else if (p.offload() == Recommendation.Offload.ALL) {
                lines.add("The Vulkan build runs every layer on the " + name + ": the model needs about "
                        + HardwareProfile.gib(p.needBytes()) + " of GPU memory and "
                        + room(p.gpu(), p.availableBytes().getAsLong()) + ".");
            } else if (p.availableBytes().isPresent()) {
                lines.add("The Vulkan build runs part of the model on the " + name + ": it needs about "
                        + HardwareProfile.gib(p.needBytes()) + " for every layer and "
                        + room(p.gpu(), p.availableBytes().getAsLong()) + "; the rest runs on the processor.");
            } else {
                lines.add("The Vulkan build runs the model on the " + name + "; its memory could not be read, so"
                        + " llama.cpp fits as many layers as are free when it starts.");
            }
            return lines;
        }

        List<Recommendation.AdapterVerdict> verdicts(Optional<Recommendation.GpuPlan> plan) {
            List<Recommendation.AdapterVerdict> verdicts = new ArrayList<>();
            for (HardwareProfile.Gpu each : hardware.gpus()) {
                if (plan.isPresent() && plan.get().gpu() == each) {
                    String backend = build.map(b -> b.accelerator() == Accelerator.METAL ? "Metal" : "Vulkan")
                            .orElse("GPU");
                    verdicts.add(new Recommendation.AdapterVerdict(each, true, backend + ", " + (plan.get().offload()
                            == Recommendation.Offload.ALL ? "all layers on the GPU" : "part of the layers on the GPU")
                            + (each.kind() == HardwareProfile.GpuKind.INTEGRATED && !each.unifiedMemory()
                                    ? " (integrated, sharing system memory)" : "") + "."));
                } else if (gpu.isPresent() && gpu.get() == each) {
                    verdicts.add(new Recommendation.AdapterVerdict(each, false,
                            "not used: no model is recommended for this machine."));
                } else {
                    verdicts.add(new Recommendation.AdapterVerdict(each, false,
                            why.getOrDefault(each, "not used.")));
                }
            }
            return verdicts;
        }
    }
}
