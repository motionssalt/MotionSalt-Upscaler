"""The model files, where they come from and what they must hash to.

Primary: the developer's (KZM.FX) current engines, mirrored on our own release. The Hugging Face
repository the original notebook uses is an optional, token-free fallback for the same bytes.
PREVIOUS is the older engine build the app shipped with; setup switches to it only if the current
build fails to load. Update a mirror by publishing a NEW release tag, then updating this file.
"""
MIRROR = 'https://github.com/motionssalt/MotionSalt-Upscaler/releases/download/'
CURRENT_URL = MIRROR + 'kroteus-v15.5-backup-2026-12-17/'
HF_URL = 'https://huggingface.co/legend2008/proteus-v3-backup/resolve/main/'
PREVIOUS_URL = MIRROR + 'v15.5-weights/'

# name -> (bytes, sha256)

ENGINES = {
    'prob-v3-fgnet-fp16-576x672-1x.trt':
        (27871084, '4e9ec8755d19a5cbcfca376a39a0c0e9f4d04531fe272cbe246dc2b2304041e8'),
    'prob-v3-fgnet-fp16-576x672-2x.trt':
        (42237380, 'c3bdab9e7f371513bac5cfac63973c8cb4b52aa2df49dc5f10e1e420d44a610f'),
    'prob-v3-fgnet-fp32-576x672-1x.trt':
        (95304316, '373442c684632f97e6d21e57590bf55d9235ae4391a449b1d954f8b8d2a2c91f'),
    'prob-v3-fgnet-fp32-576x672-2x.trt':
        (139955380, '0bfb34fc09afc2a31980989f7a995d13be60a7351d33870a1a443baaca857e21'),
}

PREVIOUS = {
    'prob-v3-fgnet-fp16-576x672-1x.trt':
        (27508252, 'df4989a1aed4986564ca2f40f5f25db0681244e9b4ddb85f4e307b7c15182df7'),
    'prob-v3-fgnet-fp16-576x672-2x.trt':
        (42208212, '749a55f4ee0d0a965712557c1adccc6d35e308d05852855c1fd116247f845579'),
    'prob-v3-fgnet-fp32-576x672-1x.trt':
        (95312380, '79eb2821161fe11b811ea1f106c9062bde7f12735c8b5eae58b3669873c9bc82'),
    'prob-v3-fgnet-fp32-576x672-2x.trt':
        (140093244, 'e5f22715c15e557c16c7b571151283221222d16f5caef862977ed1512ad07408'),
}

ONNX = {
    'prob-v3-fgnet-fp32-576x672-2x.onnx':
        (82532791, '5527d05f1eb6f4b90b54314b2b163b395fb8b90cd54441ae79471d523fc9ec96'),
}
