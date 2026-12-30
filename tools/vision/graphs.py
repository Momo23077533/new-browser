# SPDX-License-Identifier: Apache-2.0
"""Generate ONLY topology and external weight references. Requires onnx==1.18.0.
Run from a directory containing the pinned XML files and safety weights (named safety).
"""
from pathlib import Path
import base64
import hashlib
import json
import math
import xml.etree.ElementTree as ET
import zlib

from onnx import helper as h, TensorProto as T, external_data_helper as ext

dest = Path(__file__).resolve().parents[2] / 'app/src/main/assets/vision'


class Graph:
    def __init__(self, name, dims):
        self.name, self.nodes, self.tensors = name, [], []
        self.image = h.make_tensor_value_info('image', T.FLOAT, dims)

    def op(self, op, *inputs, **attrs):
        key = 'n' + str(len(self.nodes))
        self.nodes.append(h.make_node(op, list(inputs), [key], **attrs))
        return key

    def constant(self, values, dtype=T.INT64):
        key = 'c' + str(len(self.tensors))
        self.tensors.append(h.make_tensor(key, dtype, [len(values)], values))
        return key

    def weight(self, dims, offset, length, dtype):
        key = 'w' + str(len(self.tensors))
        tensor = T(name=key, dims=dims, data_type=dtype, raw_data=b'')
        assert math.prod(dims) * (2 if dtype == T.FLOAT16 else 4) == length
        ext.set_external_data(tensor, self.name + '.weights', offset, length)
        tensor.ClearField('raw_data')
        self.tensors.append(tensor)
        return key

    def save(self, outputs):
        values = [h.make_tensor_value_info(k, T.FLOAT, shape) for k, shape in outputs]
        graph = h.make_graph(self.nodes, self.name, [self.image], values, self.tensors)
        model = h.make_model(graph, ir_version=9, opset_imports=[h.make_opsetid('', 17)])
        binary = model.SerializeToString()
        (dest / (self.name + '.txt')).write_text(base64.b64encode(zlib.compress(binary, 9)).decode() + '\n')
        print(self.name, len(binary), hashlib.sha256(binary).hexdigest())


def intel(name, source, digest):
    raw = Path(source + '.xml').read_bytes()
    assert hashlib.sha256(raw).hexdigest() == digest
    root = ET.fromstring(raw)
    inputs, layers = {}, {}
    for node in root.findall('layers/layer'):
        key = node.get('id')
        layers[key] = node
        inputs[key] = {}
    for edge in root.findall('edges/edge'):
        inputs[edge.get('to-layer')][int(edge.get('to-port'))] = edge.get('from-layer')

    def dims(key):
        return [int(d.text) for d in layers[key].findall('output/port[1]/dim')]

    g = Graph(name, dims('0'))
    mapped = {'0': 'image'}

    def convert(key):
        if key in mapped:
            return mapped[key]
        node, src = layers[key], [v for _, v in sorted(inputs[key].items())]
        op, attr = node.get('type'), node.find('data')

        def ints(k):
            return list(map(int, attr.get(k).split(',')))

        def argument(i):
            return convert(src[i])

        if op == 'Const':
            assert attr.get('element_type') == 'f16'
            value = g.weight(dims(key), int(attr.get('offset')), int(attr.get('size')), T.FLOAT16)
        elif op == 'Convert':
            value = g.op('Cast', argument(0), to=T.FLOAT)
        elif op in ['Convolution', 'GroupConvolution']:
            x, w = argument(0), argument(1)
            groups = 1
            if op == 'GroupConvolution':
                groups, outputs, *shape = dims(src[1])
                w = g.op('Reshape', w, g.constant([groups*outputs, *shape]))
            value = g.op('Conv', x, w, group=groups, strides=ints('strides'),
                         dilations=ints('dilations'), pads=ints('pads_begin') + ints('pads_end'))
        elif op == 'MaxPool':
            value = g.op(op, argument(0), kernel_shape=ints('kernel'), strides=ints('strides'),
                         pads=ints('pads_begin') + ints('pads_end'), ceil_mode=int(attr.get('rounding_type') == 'ceil'))
        elif op == 'Reshape':
            value = g.op(op, argument(0), g.constant(dims(key)))
        elif op == 'Transpose':
            value = g.op(op, argument(0), perm=[0, 2, 3, 1])
        elif op in ['SoftMax', 'Concat']:
            value = g.op('Softmax' if op == 'SoftMax' else op, *map(convert, src), axis=int(attr.get('axis')))
        else:
            kind = {'Multiply': 'Mul', 'PReLU': 'PRelu', 'ReLU': 'Relu', 'Add': 'Add'}[op]
            value = g.op(kind, *map(convert, src))
        mapped[key] = value
        return value

    if name == 'gender':
        ends = ['80']  # Exclude the entire age head.
    else:
        target = next(k for k, layer in layers.items() if layer.get('type') == 'DetectionOutput')
        ends = [inputs[target][i] for i in (0, 1)]  # Decode clustered priors and NMS in Kotlin.
    g.save([(convert(k), dims(k)) for k in ends])


def marqo():
    raw = Path('safety').read_bytes()
    assert hashlib.sha256(raw).hexdigest() == '6bf2e0f64a1d20169736c2836e3a787b12379fdc08ba87f7d94a7a3d58eeefce'
    end = 8 + int.from_bytes(raw[:8], 'little')
    tensors = json.loads(raw[8:end])
    g = Graph('safety', [1, 3, 384, 384])
    op = g.op

    def weight(key):
        t = tensors.pop(key)
        start, stop = t['data_offsets']
        assert t['dtype'] == 'F32'
        return g.weight(t['shape'], end + start, stop - start, T.FLOAT)

    def linear(x, name):
        w = op('Transpose', weight(name + '.weight'), perm=[1, 0])
        return op('Add', op('MatMul', x, w), weight(name + '.bias'))

    def norm(x, name):
        return op('LayerNormalization', x, weight(name + '.weight'), weight(name + '.bias'), epsilon=1e-6)

    def scale(x, scalar):
        return op('Mul', x, g.constant([scalar], T.FLOAT))

    x = op('Conv', 'image', weight('patch_embed.proj.weight'), weight('patch_embed.proj.bias'), strides=[16, 16])
    x = op('Transpose', op('Reshape', x, g.constant([1, 192, 576])), perm=[0, 2, 1])
    x = op('Add', op('Concat', weight('cls_token'), x, axis=1), weight('pos_embed'))
    for i in range(12):
        prefix = 'blocks.%d.' % i
        qkv = linear(norm(x, prefix + 'norm1'), prefix + 'attn.qkv')
        qkv = op('Reshape', qkv, g.constant([1, 577, 3, 3, 64]))
        q, k, v = [op('Transpose', op('Gather', qkv, g.constant([n]), axis=2),
                      perm=[0, 2, 3, 1, 4] if n != 1 else [0, 2, 3, 4, 1]) for n in range(3)]
        attention = op('Softmax', op('MatMul', scale(q, .125), k), axis=-1)
        value = op('Transpose', op('MatMul', attention, v), perm=[0, 1, 3, 2, 4])
        x = op('Add', x, linear(op('Reshape', value, g.constant([1, 577, 192])), prefix + 'attn.proj'))
        f = linear(norm(x, prefix + 'norm2'), prefix + 'mlp.fc1')
        gelu = scale(op('Mul', f, op('Add', op('Erf', scale(f, 2**-.5)), g.constant([1.], T.FLOAT))), .5)
        x = op('Add', x, linear(gelu, prefix + 'mlp.fc2'))
    cls = op('Gather', norm(x, 'norm'), g.constant([0]), axis=1)
    g.save([(op('Softmax', linear(cls, 'head'), axis=-1), [1, 1, 2])])
    assert not tensors


intel('face', 'face-detection-retail-0004', 'a6639f8d01ebea0b657411c812e88e3f625646fa713b881c7c022686ef18e990')
intel('person', 'person-detection-retail-0013', '466744938e810e1154c7094503e67971773c1e0bc60c44fbf946ba77508a2efc')
intel('gender', 'age-gender-recognition-retail-0013', '347b51acfce3ddf3d9a1e6e1ccd16a1d130c1fb009c647a35243d0919d18c8d4')
marqo()
