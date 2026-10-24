package dev.voidcraft.client.lumen.runtime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What {@code llama-server} said about where it put the model as it started (ADR-0136 D10): the devices it found, the
 * device it used, how many layers it offloaded, and the memory each device holds. It is read back from the server's
 * own startup log, because a GPU that is present, or even requested, is not a GPU that is used.
 *
 * <p>The lines are b11840's at {@code -lv 4} (b11840's default verbosity, 3, prints none of them), checked against its
 * real output on an RTX 4070 Laptop GPU, a Radeon 780M and the processor build:
 * <pre>
 *   common_param:   - Vulkan0 : NVIDIA GeForce RTX 4070 Laptop GPU (7948 MiB, 7180 MiB free)
 *   common_params_fit_impl: projected to use 3150 MiB of device memory vs. 7177 MiB of free device memory
 *   llama_prepare_model_devices: using device Vulkan0 (NVIDIA GeForce RTX 4070 Laptop GPU) (0000:01:00.0)
 *       - 7177 MiB free
 *   load_tensors: offloaded 43/43 layers to GPU
 *   load_tensors:      Vulkan0 model buffer size =  2851.04 MiB
 *   llama_kv_cache:    Vulkan0 KV buffer size =   128.00 MiB
 *   sched_reserve:    Vulkan0 compute buffer size =   131.02 MiB
 * </pre>
 * The processor build also prints "offloaded 43/43 layers to GPU", with every buffer on the processor, so a layer
 * count alone never counts as GPU use: only a GPU device's model buffer does.
 *
 * @param available the GPU devices it found, from its device list
 * @param used the devices it put the model on
 * @param offloadedLayers the layers it says it offloaded
 * @param totalLayers the model's layers, output layer included
 * @param modelMiB each device's share of the weights, by device id ({@code Vulkan0}, {@code CPU_Mapped})
 * @param kvMiB each device's key-value cache
 * @param computeMiB each device's compute buffers
 * @param projectedMiB the device memory its fitting step projected it would use
 * @param freeAtFitMiB the device memory free when it fitted the model
 * @param modelName the model's {@code general.name}
 * @param contextTokens the context it was started with
 * @param errors its error lines, bounded
 */
public record LlamaStartup(List<Device> available, List<UsedDevice> used, OptionalInt offloadedLayers,
        OptionalInt totalLayers, Map<String, Double> modelMiB, Map<String, Double> kvMiB,
        Map<String, Double> computeMiB, OptionalLong projectedMiB, OptionalLong freeAtFitMiB,
        Optional<String> modelName, OptionalInt contextTokens, List<String> errors) {

    /** The most lines read: a startup log at {@code -lv 4} is 20 to 35 KB, a few hundred lines. */
    static final int MAX_LINES = 4_000;

    /** The most error lines kept. */
    static final int MAX_ERRORS = 8;

    private static final Pattern DEVICE = Pattern.compile(
            "(?:^|\\s)([A-Za-z][A-Za-z_]*\\d+)\\s*:\\s+(.+?)\\s+\\((\\d+) MiB, (\\d+) MiB free\\)\\s*$");
    private static final Pattern USING = Pattern.compile(
            "using device (\\S+) \\((.+)\\) \\(([^()]*)\\) - (\\d+) MiB free");
    private static final Pattern OFFLOADED = Pattern.compile("offloaded (\\d+)/(\\d+) layers to GPU");
    private static final Pattern BUFFER = Pattern.compile("(\\S+) (model|KV|compute) buffer size =\\s*([\\d.]+) MiB");
    private static final Pattern PROJECTED = Pattern.compile(
            "projected to use (\\d+) MiB of device memory vs\\. (\\d+) MiB of free device memory");
    private static final Pattern NAME = Pattern.compile("print_info: general\\.name\\s*=\\s*(.+?)\\s*$");
    private static final Pattern CONTEXT = Pattern.compile("llama_context: n_ctx\\s*=\\s*(\\d+)");
    private static final Pattern ERROR = Pattern.compile("^\\d+\\.\\d+\\.\\d+\\.\\d+ E (.+)$");
    private static final Pattern BARE_ERROR = Pattern.compile("(?i)^(error|failed)\\b.*");
    /**
     * A buffer in main memory rather than a GPU's: the processor's ({@code CPU}, {@code CPU_Mapped},
     * {@code CPU_REPACK}, {@code AMX}) and a GPU backend's host-side staging ({@code Vulkan_Host}). Every other buffer
     * belongs to a GPU device ({@code Vulkan0}, {@code CUDA0}); Metal's names were not seen here, which is why GPU
     * buffers are told by exclusion rather than by a pattern of their own.
     */
    private static final Pattern HOST_BUFFER = Pattern.compile("CPU.*|AMX|Host|.*_Host");

    /**
     * A GPU device as {@code llama-server} lists it.
     *
     * @param id its name for {@code --device}, such as {@code Vulkan0}
     * @param name the driver's name for it
     * @param totalMiB its memory
     * @param freeMiB its memory free when listed
     */
    public record Device(String id, String name, long totalMiB, long freeMiB) {

        public Device {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * A device the model was put on.
     *
     * @param id its name for {@code --device}
     * @param name the driver's name for it
     * @param busId its PCI location, or {@code unknown id}
     * @param freeMiB its memory free before the model loaded
     */
    public record UsedDevice(String id, String name, String busId, long freeMiB) {
    }

    public LlamaStartup {
        available = List.copyOf(available);
        used = List.copyOf(used);
        Objects.requireNonNull(offloadedLayers, "offloadedLayers");
        Objects.requireNonNull(totalLayers, "totalLayers");
        modelMiB = Map.copyOf(modelMiB);
        kvMiB = Map.copyOf(kvMiB);
        computeMiB = Map.copyOf(computeMiB);
        Objects.requireNonNull(projectedMiB, "projectedMiB");
        Objects.requireNonNull(freeAtFitMiB, "freeAtFitMiB");
        Objects.requireNonNull(modelName, "modelName");
        Objects.requireNonNull(contextTokens, "contextTokens");
        errors = List.copyOf(errors);
    }

    /**
     * Reads a startup log.
     *
     * @param log what the server wrote to standard error (and standard output) from its start
     * @return what it said
     */
    public static LlamaStartup parse(String log) {
        List<Device> available = new ArrayList<>();
        List<UsedDevice> used = new ArrayList<>();
        OptionalInt offloaded = OptionalInt.empty();
        OptionalInt total = OptionalInt.empty();
        Map<String, Double> model = new LinkedHashMap<>();
        Map<String, Double> kv = new LinkedHashMap<>();
        Map<String, Double> compute = new LinkedHashMap<>();
        OptionalLong projected = OptionalLong.empty();
        OptionalLong freeAtFit = OptionalLong.empty();
        Optional<String> name = Optional.empty();
        OptionalInt context = OptionalInt.empty();
        List<String> errors = new ArrayList<>();
        int read = 0;
        for (String raw : log.split("\\R")) {
            if (++read > MAX_LINES) {
                break;
            }
            String line = raw.replaceAll("\\p{Cntrl}", "");
            Matcher m = DEVICE.matcher(line);
            if (m.find() && !line.contains("using device") && available.size() < GpuProbe.MAX_ADAPTERS) {
                Device device = new Device(m.group(1), m.group(2).strip(), Long.parseLong(m.group(3)),
                        Long.parseLong(m.group(4)));
                if (available.stream().noneMatch(d -> d.id().equals(device.id()))) {
                    available.add(device);
                }
                continue;
            }
            m = USING.matcher(line);
            if (m.find() && used.size() < GpuProbe.MAX_ADAPTERS) {
                used.add(new UsedDevice(m.group(1), m.group(2).strip(), m.group(3), Long.parseLong(m.group(4))));
                continue;
            }
            m = OFFLOADED.matcher(line);
            if (m.find()) {
                offloaded = OptionalInt.of(Integer.parseInt(m.group(1)));
                total = OptionalInt.of(Integer.parseInt(m.group(2)));
                continue;
            }
            m = BUFFER.matcher(line);
            if (m.find()) {
                Map<String, Double> into = switch (m.group(2)) {
                    case "model" -> model;
                    case "KV" -> kv;
                    default -> compute;
                };
                into.merge(m.group(1), Double.parseDouble(m.group(3)), Double::sum);
                continue;
            }
            m = PROJECTED.matcher(line);
            if (m.find()) {
                projected = OptionalLong.of(Long.parseLong(m.group(1)));
                freeAtFit = OptionalLong.of(Long.parseLong(m.group(2)));
                continue;
            }
            m = NAME.matcher(line);
            if (m.find() && name.isEmpty()) {
                name = Optional.of(m.group(1));
                continue;
            }
            m = CONTEXT.matcher(line);
            if (m.find() && context.isEmpty()) {
                context = OptionalInt.of(Integer.parseInt(m.group(1)));
                continue;
            }
            m = ERROR.matcher(line);
            String error = m.find() ? m.group(1).strip() : BARE_ERROR.matcher(line.strip()).matches() ? line.strip()
                    : null;
            if (error != null && errors.size() < MAX_ERRORS) {
                errors.add(error.length() <= 300 ? error : error.substring(0, 300) + "...");
            }
        }
        return new LlamaStartup(available, used, offloaded, total, model, kv, compute, projected, freeAtFit, name,
                context, errors);
    }

    /**
     * Reads {@code llama-server --list-devices}.
     *
     * @param output its output; the processor build prints {@code (none)}
     * @return the GPU devices it lists
     */
    public static List<Device> parseDeviceList(String output) {
        return parse(output).available();
    }

    /** @return the weights on GPU devices, in MiB */
    public double gpuModelMiB() {
        return gpuSum(modelMiB);
    }

    /** @return everything this launch holds on GPU devices (weights, cache, compute buffers), in MiB */
    public double gpuTotalMiB() {
        return gpuSum(modelMiB) + gpuSum(kvMiB) + gpuSum(computeMiB);
    }

    /** @return whether any of the model's weights are on a GPU */
    public boolean onGpu() {
        return gpuModelMiB() > 0;
    }

    /** @return the layers on a GPU: the offloaded count when weights are on one, otherwise none */
    public int gpuLayers() {
        return onGpu() ? offloadedLayers.orElse(0) : 0;
    }

    /** @return whether every layer is on a GPU */
    public boolean allLayersOnGpu() {
        return onGpu() && offloadedLayers.isPresent() && totalLayers.isPresent()
                && offloadedLayers.getAsInt() >= totalLayers.getAsInt();
    }

    /** @return the device names the weights went to, joined, or {@code "processor"} */
    public String deviceNames() {
        if (!onGpu()) {
            return "processor";
        }
        List<String> names = new ArrayList<>();
        for (UsedDevice device : used) {
            names.add(device.name() + " (" + device.id() + ")");
        }
        return names.isEmpty() ? "GPU" : String.join(", ", names);
    }

    /**
     * @return one line for the status, such as {@code 43/43 layers on NVIDIA GeForce RTX 4070 Laptop GPU (Vulkan0),
     *     3150 MiB of GPU memory}
     */
    public String offloadLine() {
        if (!onGpu()) {
            return "on the processor: no layer is on a GPU";
        }
        String layers = offloadedLayers.isPresent() && totalLayers.isPresent()
                ? offloadedLayers.getAsInt() + "/" + totalLayers.getAsInt() + " layers" : "layers";
        return String.format(Locale.ROOT, "%s on %s, %.0f MiB of GPU memory", layers, deviceNames(), gpuTotalMiB());
    }

    /**
     * Why a launch that asked for a GPU did not get all of the model onto one, from what the server said.
     *
     * @return the reason, empty when every layer is on a GPU
     */
    public Optional<String> shortfall() {
        return shortfall(OptionalInt.empty());
    }

    /**
     * Why a launch that asked for a GPU did not get the layers it asked for onto one.
     *
     * @param requestedLayers the layer count the player set ({@code -ngl N}), empty for {@code auto}
     * @return the reason, empty when the GPU holds every layer, or every layer the player asked for
     */
    public Optional<String> shortfall(OptionalInt requestedLayers) {
        if (allLayersOnGpu()) {
            return Optional.empty();
        }
        if (requestedLayers.isPresent() && onGpu()
                && gpuLayers() >= Math.min(requestedLayers.getAsInt(), totalLayers.orElse(Integer.MAX_VALUE))) {
            return Optional.empty();
        }
        if (available.isEmpty() && used.isEmpty()) {
            return Optional.of("llama-server found no GPU device it can use"
                    + (errors.isEmpty() ? "" : " (" + errors.get(0) + ")"));
        }
        if (!onGpu()) {
            String free = freeAtFitMiB.isPresent() ? " (" + freeAtFitMiB.getAsLong() + " MiB free when it started)"
                    : "";
            return Optional.of("llama-server put no layer on the GPU" + free
                    + (errors.isEmpty() ? "" : ": " + errors.get(0)));
        }
        String free = freeAtFitMiB.isPresent() ? freeAtFitMiB.getAsLong() + " MiB" : "the memory";
        return Optional.of("only " + gpuLayers() + " of " + totalLayers.orElse(0) + " layers fit in " + free
                + " free on the GPU when it started; the rest run on the processor");
    }

    private static double gpuSum(Map<String, Double> buffers) {
        double sum = 0;
        for (Map.Entry<String, Double> entry : buffers.entrySet()) {
            if (!HOST_BUFFER.matcher(entry.getKey()).matches()) {
                sum += entry.getValue();
            }
        }
        return sum;
    }
}
