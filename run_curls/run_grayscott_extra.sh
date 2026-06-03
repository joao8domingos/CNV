#!/bin/bash

echo "=== GRAYSCOTT — SÓ TESTES NOVOS ==="

# Varredura densa de size de 16 em 16
echo "--- Varredura densa size ---"
for size in $(seq 16 16 512); do
    for iters in 1000 5000 10000; do
        for seed in center ring stripe; do
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=false&seedMode=$seed" > /dev/null
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=true&seedMode=$seed" > /dev/null
        done
    done
done

# Varredura densa de maxIterations até 15000
echo "--- Varredura densa maxIterations ---"
for size in 64 128 256 384 512; do
    for iters in $(seq 9000 500 15000); do
        for seed in center ring stripe; do
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=false&seedMode=$seed" > /dev/null
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=true&seedMode=$seed" > /dev/null
        done
    done
done

# Varredura densa de F
echo "--- Varredura densa F ---"
for size in 64 128 256 384; do
    for iters in 2000 5000 8000; do
        for seed in center ring stripe; do
            for f in 0.005 0.015 0.025 0.035 0.045 0.055 0.065 0.070; do
                curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=$f&k=0.062&stopOnExtinction=false&seedMode=$seed" > /dev/null
                curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=$f&k=0.062&stopOnExtinction=true&seedMode=$seed" > /dev/null
            done
        done
    done
done

# Varredura densa de K
echo "--- Varredura densa K ---"
for size in 64 128 256 384; do
    for iters in 2000 5000 8000; do
        for seed in center ring stripe; do
            for k in 0.040 0.042 0.044 0.046 0.048 0.052 0.054 0.056 0.058 0.064 0.066 0.068 0.072 0.074 0.076 0.078 0.080; do
                curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=$k&stopOnExtinction=false&seedMode=$seed" > /dev/null
                curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=$k&stopOnExtinction=true&seedMode=$seed" > /dev/null
            done
        done
    done
done

# Size muito pequeno
echo "--- Size muito pequeno ---"
for size in 8 12 16 20 24 28; do
    for iters in 100 500 1000 5000 10000; do
        for seed in center ring stripe; do
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=false&seedMode=$seed" > /dev/null
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=true&seedMode=$seed" > /dev/null
        done
    done
done

# Size grande
echo "--- Size grande ---"
for size in 576 640 704 768; do
    for iters in 500 1000 2000 5000; do
        for seed in center ring stripe; do
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=false&seedMode=$seed" > /dev/null
            curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=true&seedMode=$seed" > /dev/null
        done
    done
done

echo "GrayScott done: $(wc -l < metrics_grayscott.csv) registos"
echo "=== CONCLUÍDO ==="
