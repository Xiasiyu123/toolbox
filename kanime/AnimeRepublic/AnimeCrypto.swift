import Foundation
import CommonCrypto

// MARK: - 2048 位定点大数（64 × 32-bit limbs，小端）与 Montgomery 幂模
// 用于解密接口响应外层 RSA：c^D mod N，N/D 各 2048 位。

struct Big2048 {
    static let K = 64
    var w: [UInt32]

    init(_ w: [UInt32] = []) {
        var a = w
        if a.count > Big2048.K { a = Array(a.prefix(Big2048.K)) }
        if a.count < Big2048.K { a += [UInt32](repeating: 0, count: Big2048.K - a.count) }
        self.w = a
    }

    init(bytes: Data) {
        var b = [UInt8](bytes)
        if b.count > 256 { b = Array(b.suffix(256)) }
        if b.count < 256 { b = [UInt8](repeating: 0, count: 256 - b.count) + b }
        var limbs = [UInt32](repeating: 0, count: Big2048.K)
        for i in 0..<Big2048.K {
            let o = (Big2048.K - 1 - i) * 4
            limbs[i] = (UInt32(b[o]) << 24) | (UInt32(b[o + 1]) << 16) | (UInt32(b[o + 2]) << 8) | UInt32(b[o + 3])
        }
        self.w = limbs
    }

    init(hex: String) {
        var h = hex
        if h.hasPrefix("0x") { h.removeFirst(2) }
        if h.count % 2 == 1 { h = "0" + h }
        var data = Data()
        var idx = h.startIndex
        while idx < h.endIndex {
            let next = h.index(idx, offsetBy: 2)
            let byte = UInt8(h[idx..<next], radix: 16) ?? 0
            data.append(byte)
            idx = next
        }
        self.init(bytes: data)
    }

    func toBytes() -> Data {
        var out = [UInt8](repeating: 0, count: 256)
        for i in 0..<Big2048.K {
            let limb = w[i]
            let o = (Big2048.K - 1 - i) * 4
            out[o] = UInt8((limb >> 24) & 0xff)
            out[o + 1] = UInt8((limb >> 16) & 0xff)
            out[o + 2] = UInt8((limb >> 8) & 0xff)
            out[o + 3] = UInt8(limb & 0xff)
        }
        return Data(out)
    }

    var topBit: Int {
        for i in stride(from: Big2048.K - 1, through: 0, by: -1) where w[i] != 0 {
            return i * 32 + (31 - w[i].leadingZeroBitCount)
        }
        return -1
    }

    func bit(_ i: Int) -> Bool {
        (w[i >> 5] >> UInt32(i & 31)) & 1 == 1
    }

    static func cmp(_ a: Big2048, _ b: Big2048) -> Int {
        for i in stride(from: K - 1, through: 0, by: -1) {
            if a.w[i] != b.w[i] { return a.w[i] > b.w[i] ? 1 : -1 }
        }
        return 0
    }

    /// a - b，要求 a >= b（否则按 2^2048 取模）
    static func sub(_ a: Big2048, _ b: Big2048) -> Big2048 {
        var r = [UInt32](repeating: 0, count: K)
        var borrow: UInt64 = 0
        for i in 0..<K {
            let av = UInt64(a.w[i])
            let bv = UInt64(b.w[i]) + borrow
            if av >= bv {
                r[i] = UInt32(av - bv)
                borrow = 0
            } else {
                r[i] = UInt32(av &+ (1 << 32) &- bv)
                borrow = 1
            }
        }
        return Big2048(r)
    }

    /// 原地左移 1 位，返回移出的最高位
    mutating func shl1() -> Bool {
        var carry: UInt32 = 0
        for i in 0..<Big2048.K {
            let next = w[i] >> 31
            w[i] = (w[i] << 1) | carry
            carry = next
        }
        return carry != 0
    }
}

final class MontCtx {
    let n: Big2048
    let n0inv: UInt32
    let r2: Big2048

    init(modulus: Big2048) {
        self.n = modulus
        let n0 = modulus.w[0]
        var inv: UInt32 = 1
        for _ in 0..<6 {
            inv = inv &* (2 &- n0 &* inv)
        }
        self.n0inv = 0 &- inv

        // R^2 mod N：R = 2^2048，从 1 开始左移 4096 次并每步取模
        var value = Big2048([1])
        for _ in 0..<(2 * 2048) {
            let carry = value.shl1()
            if carry || Big2048.cmp(value, modulus) >= 0 {
                value = Big2048.sub(value, modulus)
            }
        }
        self.r2 = value
    }

    /// Montgomery 乘法 CIOS（结果 = a*b*R^-1 mod N）
    func montMul(_ a: Big2048, _ b: Big2048) -> Big2048 {
        let K = Big2048.K
        var t = [UInt32](repeating: 0, count: K + 2)
        let aw = a.w, bw = b.w, nw = n.w
        for i in 0..<K {
            var carry: UInt64 = 0
            let bi = UInt64(bw[i])
            for j in 0..<K {
                let uv = UInt64(t[j]) + UInt64(aw[j]) * bi + carry
                t[j] = UInt32(truncatingIfNeeded: uv)
                carry = uv >> 32
            }
            let uv1 = UInt64(t[K]) + carry
            t[K] = UInt32(truncatingIfNeeded: uv1)
            t[K + 1] = UInt32(uv1 >> 32)

            let m = t[0] &* n0inv
            var c2: UInt64 = (UInt64(t[0]) + UInt64(m) * UInt64(nw[0])) >> 32
            if K > 1 {
                for j in 1..<K {
                    let uv2 = UInt64(t[j]) + UInt64(m) * UInt64(nw[j]) + c2
                    t[j - 1] = UInt32(truncatingIfNeeded: uv2)
                    c2 = uv2 >> 32
                }
            }
            let uv3 = UInt64(t[K]) + c2
            t[K - 1] = UInt32(truncatingIfNeeded: uv3)
            t[K] = t[K + 1] &+ UInt32(uv3 >> 32)
        }
        var res = Big2048(Array(t[0..<K]))
        if t[K] != 0 || Big2048.cmp(res, n) >= 0 {
            res = Big2048.sub(res, n)
        }
        return res
    }

    func pow(_ base: Big2048, _ exp: Big2048) -> Big2048 {
        let baseM = montMul(base, r2)
        var res = montMul(Big2048([1]), r2)
        let top = exp.topBit
        if top >= 0 {
            for i in stride(from: top, through: 0, by: -1) {
                res = montMul(res, res)
                if exp.bit(i) { res = montMul(res, baseM) }
            }
        }
        return montMul(res, Big2048([1]))
    }
}

// MARK: - AES-CBC / MD5（CommonCrypto）

enum AnimeCrypto {
    static func md5Hex(_ text: String) -> String {
        let bytes = Array(text.utf8)
        var digest = [UInt8](repeating: 0, count: Int(CC_MD5_DIGEST_LENGTH))
        if !bytes.isEmpty {
            bytes.withUnsafeBytes { raw in
                _ = CC_MD5(raw.baseAddress, CC_LONG(bytes.count), &digest)
            }
        }
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    static func base64(_ data: Data) -> String { data.base64EncodedString() }

    static func aesCBC(encrypt: Bool, data: Data, key: Data, iv: Data) -> Data? {
        let outCapacity = data.count + kCCBlockSizeAES128
        var out = Data(count: outCapacity)
        var outLen = 0
        let status = out.withUnsafeMutableBytes { outBuf -> CCCryptorStatus in
            data.withUnsafeBytes { inBuf -> CCCryptorStatus in
                key.withUnsafeBytes { keyBuf -> CCCryptorStatus in
                    iv.withUnsafeBytes { ivBuf -> CCCryptorStatus in
                        CCCrypt(encrypt ? CCOperation(kCCEncrypt) : CCOperation(kCCDecrypt),
                                CCAlgorithm(kCCAlgorithmAES),
                                CCOptions(kCCOptionPKCS7Padding),
                                keyBuf.baseAddress, key.count,
                                ivBuf.baseAddress,
                                inBuf.baseAddress, data.count,
                                outBuf.baseAddress, outCapacity, &outLen)
                    }
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        return out.prefix(outLen)
    }

    static func aesEncryptBase64(_ plain: String, key: String, iv: String) -> String? {
        guard let data = plain.data(using: .utf8),
              let out = aesCBC(encrypt: true, data: data, key: Data(key.utf8), iv: Data(iv.utf8)) else { return nil }
        return out.base64EncodedString()
    }

    static func aesDecryptBase64(_ base64Text: String, key: String, iv: String) -> String? {
        guard let data = Data(base64Encoded: base64Text),
              let out = aesCBC(encrypt: false, data: data, key: Data(key.utf8), iv: Data(iv.utf8)) else { return nil }
        return String(data: out, encoding: .utf8) ?? String(decoding: out, as: UTF8.self)
    }
}
