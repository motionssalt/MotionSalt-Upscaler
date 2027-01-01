"""How one tile gets through the model: TensorRT (optionally replayed from a CUDA graph) or ONNX Runtime."""
import contextlib


class TrtRunner:
    """Persistent I/O tensors + execute_async_v3 on one dedicated torch stream.

    graph_factory is injectable so capture failure can be tested without a GPU.
    """

    def __init__(self, context, input_name, output_name, input_tensor, output_tensor, stream,
                 stream_context, graph_factory=None, log=lambda _: None):
        self.context = context
        self.input, self.output = input_tensor, output_tensor
        self.stream = stream
        self.stream_context = stream_context or contextlib.nullcontext
        self.log = log
        self.graph = None
        context.set_tensor_address(input_name, input_tensor.data_ptr())
        context.set_tensor_address(output_name, output_tensor.data_ptr())
        self._graph_factory = graph_factory

    def execute(self):
        if not self.context.execute_async_v3(self.stream.cuda_stream):
            raise RuntimeError('TensorRT execute_async_v3 reported failure')

    def capture_graph(self):
        """Record one execute into a CUDA graph. Any failure leaves plain execution active."""
        self.graph = None
        if self._graph_factory is None:
            self.log('CUDA graph: not available; using execute_async_v3')
            return False
        try:
            with self.stream_context(self.stream):
                # first use a non-trivial input so the replay can be compared with direct execution
                self.input.fill_(0.25)
                self.execute()
                self.stream.synchronize()
                direct = self.output.clone()
                graph = self._graph_factory()
                graph.capture_begin()
                try:
                    self.execute()
                finally:
                    graph.capture_end()
                self.output.zero_()
                graph.replay()
                self.stream.synchronize()
                if not bool(((self.output.float() - direct.float()).abs() <= 2e-2).all()):
                    raise RuntimeError('replayed output differs from direct execution')
            self.graph = graph
            self.log('CUDA graph: captured; tiles are replayed')
            return True
        except Exception as exc:  # noqa: BLE001
            self.log(f'CUDA graph: capture failed ({exc}); using execute_async_v3')
            return False

    def run(self):
        if self.graph is not None:
            self.graph.replay()
        else:
            self.execute()
        return self.output


class OrtRunner:
    """ONNX fallback: slow (host round trip per tile), used only when TensorRT cannot load."""

    def __init__(self, session, input_name, input_tensor, to_device):
        self.session, self.input_name = session, input_name
        self.input = input_tensor
        self.to_device = to_device

    def run(self):
        out = self.session.run(None, {self.input_name: self.input.cpu().numpy()})[0]
        return self.to_device(out)
