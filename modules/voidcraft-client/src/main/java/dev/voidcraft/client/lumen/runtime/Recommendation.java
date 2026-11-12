package dev.voidcraft.client.lumen.runtime;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Which local model the settings screen suggests for this machine, which {@code llama-server} build and GPU it would
 * run on, and why (ADR-0136 D10). It is advice and never a gate: the player may download any tier, choose the
 * processor or another GPU, or use a cloud provider, whatever it says. {@link ModelCatalog#recommend} documents the
 * rules.
 *
 * @param verdict whether local inference is advised
 * @param model the suggested language model, when one is
 * @param build the suggested {@code llama-server} build, when the platform has one
 * @param threads the threads {@code llama-server} would be started with, leaving the game its share
 * @param reasons the reasoning, one plain sentence each, in the order it was decided
 * @param gpu the GPU the model would run on, and how much of it fits there; empty for the processor
 * @param adapters what was decided for each graphics adapter found, in the order they were found
 */
public record Recommendation(Verdict verdict, Optional<ModelCatalog.ModelEntry> model,
        Optional<ModelCatalog.RuntimeBuild> build, int threads, List<String> reasons, Optional<GpuPlan> gpu,
        List<AdapterVerdict> adapters) {

    /** The recommendation's headline. */
    public enum Verdict {
        /** A tier fits beside the game. */
        RECOMMENDED,
        /** No tier fits comfortably; the player may still try one. */
        NOT_ADVISED,
        /** No official build exists for this platform. */
        NO_BUILD_FOR_PLATFORM
    }

    /** How much of the model is planned onto the GPU. */
    public enum Offload {
        /** Every layer, with llama.cpp's own margin to spare. */
        ALL,
        /** As many layers as its free memory holds; the rest run on the processor. */
        PARTIAL
    }

    /**
     * The GPU a model is planned onto.
     *
     * @param gpu the adapter
     * @param offload how much of the model fits on it
     * @param needBytes what the model holds on a GPU with every layer there (weights, cache and compute buffers)
     * @param availableBytes the adapter's memory the model may use, its free memory less llama.cpp's margin; empty for
     *     an integrated or unified GPU, whose memory is main memory
     */
    public record GpuPlan(HardwareProfile.Gpu gpu, Offload offload, long needBytes, OptionalLong availableBytes) {

        public GpuPlan {
            Objects.requireNonNull(gpu, "gpu");
            Objects.requireNonNull(offload, "offload");
            Objects.requireNonNull(availableBytes, "availableBytes");
        }
    }

    /**
     * What was decided for one graphics adapter.
     *
     * @param gpu the adapter
     * @param used whether the model would run on it
     * @param reason why, in one sentence
     */
    public record AdapterVerdict(HardwareProfile.Gpu gpu, boolean used, String reason) {

        public AdapterVerdict {
            Objects.requireNonNull(gpu, "gpu");
            Objects.requireNonNull(reason, "reason");
        }

        /**
         * @return one line for the settings screen, such as {@code NVIDIA GeForce RTX 4070 Laptop GPU, 8.0 GiB: Vulkan,
         *     all layers on the GPU}
         */
        public String line() {
            String memory = gpu.memoryBytes().isPresent() && gpu.kind() == HardwareProfile.GpuKind.DISCRETE
                    ? ", " + HardwareProfile.gib(gpu.memoryBytes().getAsLong()) : "";
            String kind = gpu.kind() == HardwareProfile.GpuKind.INTEGRATED ? " (integrated)" : "";
            return gpu.name() + kind + memory + ": " + reason;
        }
    }

    public Recommendation {
        Objects.requireNonNull(verdict, "verdict");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(build, "build");
        reasons = List.copyOf(reasons);
        Objects.requireNonNull(gpu, "gpu");
        adapters = List.copyOf(adapters);
        if ((verdict == Verdict.RECOMMENDED) != model.isPresent()) {
            throw new IllegalArgumentException("a recommendation names a model exactly when it recommends one");
        }
        if (gpu.isPresent() && build.map(b -> b.accelerator() == ModelCatalog.Accelerator.CPU).orElse(true)) {
            throw new IllegalArgumentException("a GPU is planned only with a build that can use one");
        }
    }

    /**
     * A recommendation that plans no GPU and names no adapter.
     *
     * @param verdict whether local inference is advised
     * @param model the suggested model
     * @param build the suggested build
     * @param threads the thread count
     * @param reasons why
     */
    public Recommendation(Verdict verdict, Optional<ModelCatalog.ModelEntry> model,
            Optional<ModelCatalog.RuntimeBuild> build, int threads, List<String> reasons) {
        this(verdict, model, build, threads, reasons, Optional.empty(), List.of());
    }

    /** @return one line for the settings screen's heading */
    public String headline() {
        return switch (verdict) {
            case RECOMMENDED -> "Suggested: " + model.orElseThrow().name() + " " + where();
            case NOT_ADVISED -> "Local inference is not advised on this machine; you can still try it.";
            case NO_BUILD_FOR_PLATFORM -> "No local runtime is published for this platform.";
        };
    }

    /** @return where the model would run, such as {@code on the processor, 14 threads} */
    public String where() {
        if (gpu.isEmpty()) {
            return "on the processor, " + threads + (threads == 1 ? " thread" : " threads");
        }
        GpuPlan plan = gpu.get();
        String backend = build.map(b -> b.accelerator() == ModelCatalog.Accelerator.METAL ? "Metal" : "Vulkan")
                .orElse("GPU");
        return "on the " + plan.gpu().name() + " (" + backend + ", " + (plan.offload() == Offload.ALL
                ? "all layers on the GPU)" : "part of the layers on the GPU)");
    }
}
