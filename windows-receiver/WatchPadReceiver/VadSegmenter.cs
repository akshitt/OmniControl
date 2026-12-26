using System.Buffers.Binary;

namespace WatchPadReceiver;

/// <summary>
/// Energy-based 16 kHz mono PCM Voice Activity Detector + phrase segmenter.
/// Buffers a 300ms pre-roll, flushes after ~450ms trailing silence or 3.5s max segment.
/// </summary>
public sealed class VadSegmenter
{
    public const int SampleRate = 16_000;
    public const int FrameSamples = 320; // 20ms per frame

    private readonly float _speechRmsThreshold;
    private readonly int _preRollFrames;
    private readonly int _silenceHangoverFrames;
    private readonly int _maxSegmentFrames;
    private readonly int _minEmitSamples;

    private readonly Queue<float[]> _preRoll = new();
    private readonly List<float[]> _activeFrames = new();
    private readonly List<float> _activeFrameRms = new();

    private byte? _pendingOddByte;
    private readonly List<float> _pendingSamples = new(FrameSamples);
    private bool _inSpeech;
    private int _consecutiveSpeechFrames;
    private int _trailingSilenceFrames;

    public VadSegmenter(
        float speechRmsThreshold = 0.015f,
        int preRollFrames = 15,          // 300ms
        int silenceHangoverFrames = 23,  // 460ms
        int maxSegmentFrames = 175,      // 3.5s
        int minEmitSamples = 4_000)      // 250ms
    {
        _speechRmsThreshold = speechRmsThreshold;
        _preRollFrames = preRollFrames;
        _silenceHangoverFrames = silenceHangoverFrames;
        _maxSegmentFrames = maxSegmentFrames;
        _minEmitSamples = minEmitSamples;
    }

    public List<float[]> AddPcm16(ReadOnlySpan<byte> pcmBytes)
    {
        var output = new List<float[]>();
        int offset = 0;

        if (_pendingOddByte.HasValue && pcmBytes.Length > 0)
        {
            short sample = (short)(_pendingOddByte.Value | (pcmBytes[0] << 8));
            _pendingOddByte = null;
            offset = 1;
            PushSample(sample / 32768f, output);
        }

        while (offset + 1 < pcmBytes.Length)
        {
            short sample = BinaryPrimitives.ReadInt16LittleEndian(pcmBytes.Slice(offset, 2));
            offset += 2;
            PushSample(sample / 32768f, output);
        }

        if (offset < pcmBytes.Length)
        {
            _pendingOddByte = pcmBytes[offset];
        }

        return output;
    }

    public float[]? Flush()
    {
        if (_pendingSamples.Count > 0)
        {
            var tail = _pendingSamples.ToArray();
            _pendingSamples.Clear();
            if (_inSpeech)
            {
                _activeFrames.Add(tail);
                _activeFrameRms.Add(ComputeRms(tail));
            }
        }

        _pendingOddByte = null;
        float[]? result = null;
        if (_inSpeech)
        {
            result = ConcatenateFrames(_activeFrames, _activeFrames.Count);
            if (result.Length < _minEmitSamples)
            {
                result = null;
            }
        }

        ResetState();
        return result;
    }

    public void Reset()
    {
        _pendingOddByte = null;
        _pendingSamples.Clear();
        ResetState();
    }

    private void PushSample(float sample, List<float[]> output)
    {
        _pendingSamples.Add(sample);
        if (_pendingSamples.Count < FrameSamples)
        {
            return;
        }

        float[] frame = _pendingSamples.ToArray();
        _pendingSamples.Clear();
        ProcessFrame(frame, output);
    }

    private void ProcessFrame(float[] frame, List<float[]> output)
    {
        float rms = ComputeRms(frame);
        bool isSpeech = rms >= _speechRmsThreshold;

        if (!_inSpeech)
        {
            if (isSpeech)
            {
                _consecutiveSpeechFrames++;
                _preRoll.Enqueue(frame);
                while (_preRoll.Count > _preRollFrames + _consecutiveSpeechFrames)
                {
                    _preRoll.Dequeue();
                }

                // Require 2 consecutive speech frames (40ms) to ignore single sharp clicks
                if (_consecutiveSpeechFrames >= 2)
                {
                    _inSpeech = true;
                    _trailingSilenceFrames = 0;
                    while (_preRoll.Count > 0)
                    {
                        float[] pre = _preRoll.Dequeue();
                        _activeFrames.Add(pre);
                        _activeFrameRms.Add(ComputeRms(pre));
                    }
                }
            }
            else
            {
                _consecutiveSpeechFrames = 0;
                _preRoll.Enqueue(frame);
                while (_preRoll.Count > _preRollFrames)
                {
                    _preRoll.Dequeue();
                }
            }
            return;
        }

        _activeFrames.Add(frame);
        _activeFrameRms.Add(rms);

        if (isSpeech)
        {
            _trailingSilenceFrames = 0;
        }
        else
        {
            _trailingSilenceFrames++;
        }

        if (_trailingSilenceFrames >= _silenceHangoverFrames)
        {
            // Trim excess trailing silence beyond 150ms (7 frames) for cleaner Whisper input
            int trim = Math.Max(0, _trailingSilenceFrames - 7);
            int emitCount = _activeFrames.Count - trim;
            float[] segment = ConcatenateFrames(_activeFrames, emitCount);
            if (segment.Length >= _minEmitSamples)
            {
                output.Add(segment);
            }
            ResetState();
            return;
        }

        if (_activeFrames.Count >= _maxSegmentFrames)
        {
            // Split at lowest-energy frame in the final 25 frames (~500ms) so words aren't mid-cut
            int searchStart = Math.Max(1, _activeFrames.Count - 25);
            int splitIdx = _activeFrames.Count;
            float minRms = float.MaxValue;
            for (int i = searchStart; i < _activeFrames.Count; i++)
            {
                if (_activeFrameRms[i] < minRms)
                {
                    minRms = _activeFrameRms[i];
                    splitIdx = i + 1;
                }
            }

            float[] head = ConcatenateFrames(_activeFrames, splitIdx);
            if (head.Length >= _minEmitSamples)
            {
                output.Add(head);
            }

            var carryFrames = _activeFrames.Skip(splitIdx).ToList();
            var carryRms = _activeFrameRms.Skip(splitIdx).ToList();
            _activeFrames.Clear();
            _activeFrameRms.Clear();
            _activeFrames.AddRange(carryFrames);
            _activeFrameRms.AddRange(carryRms);
            _trailingSilenceFrames = 0;
        }
    }

    private void ResetState()
    {
        _inSpeech = false;
        _consecutiveSpeechFrames = 0;
        _trailingSilenceFrames = 0;
        _preRoll.Clear();
        _activeFrames.Clear();
        _activeFrameRms.Clear();
    }

    private static float ComputeRms(float[] samples)
    {
        double sumSq = 0;
        for (int i = 0; i < samples.Length; i++)
        {
            float s = samples[i];
            sumSq += s * s;
        }
        return (float)Math.Sqrt(sumSq / samples.Length);
    }

    private static float[] ConcatenateFrames(List<float[]> frames, int count)
    {
        int clamped = Math.Clamp(count, 0, frames.Count);
        int total = 0;
        for (int i = 0; i < clamped; i++)
        {
            total += frames[i].Length;
        }

        var merged = new float[total];
        int pos = 0;
        for (int i = 0; i < clamped; i++)
        {
            float[] f = frames[i];
            Array.Copy(f, 0, merged, pos, f.Length);
            pos += f.Length;
        }
        return merged;
    }
}
