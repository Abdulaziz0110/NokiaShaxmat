"""Quantizes a trained network (train.c output) to res/net.bin. usage: export.py net.bin H KB out.bin"""
import sys, numpy as np
H, KB = int(sys.argv[2]), int(sys.argv[3])
QA, QB, S, OB = 181, 64, 300, 8
d = np.fromfile(sys.argv[1], dtype='<f4')
ft = 768 * (KB + 1 if KB > 1 else 1)
W = d[:ft * H].reshape(ft, H); p = ft * H
B = d[p:p + H]; p += H
O = d[p:p + OB * 2 * H].reshape(OB, 2 * H); p += OB * 2 * H
OBias = d[p:p + OB]
if KB > 1:
    W = (W[768:].reshape(KB, 768, H) + W[:768][None]).reshape(KB * 768, H)
qw = np.rint(W * QA).astype(int); qb = np.rint(B * QA).astype(int)
qo = np.rint(O * QB).astype(int); qob = np.rint(OBias * QA * QB).astype(int)
# overflow bounds: accumulator lanes are 16 bit, the output sum is 32 bit
worst = np.abs(qb).max() + 32 * np.abs(qw).max()
assert worst < 32767, worst
assert (np.abs(qo).sum(1) * QA * QA).max() < 2**31 - 1, (np.abs(qo).sum(1) * QA * QA).max()
out = bytearray([0x4E, 1, H, KB])
def put(v):
    v = int(v)
    if -127 <= v <= 127: out.append(v & 255)
    else: out.append(128); out.append((v >> 8) & 255); out.append(v & 255)
for x in qb: put(x)
for x in qw.reshape(-1): put(x)
for x in qo.reshape(-1): put(x)
for x in qob:
    x = int(x) & 0xFFFFFFFF
    out += x.to_bytes(4, 'big')
open(sys.argv[4], 'wb').write(out)
print('bytes', len(out), 'max |w|', np.abs(qw).max(), 'escapes', (np.abs(qw) > 127).mean(), 'max |o|', np.abs(qo).max(), 'worst acc', worst)
