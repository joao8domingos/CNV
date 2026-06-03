#!/bin/bash

echo "=== FRACTALS ==="
for w in 100 200 300 400 500 600 700 800 900 1000 1200 1400 1600 1800 2000; do
    for h in 100 200 300 400 500 600 700 800 900 1000 1200 1400 1600 1800; do
        for iters in 50 100 150 200 250 300 400 500; do
            curl -s "http://127.0.0.1:8000/fractals?w=$w&h=$h&iterations=$iters" > /dev/null
        done
    done
done
echo "Fractals done: $(wc -l < metrics_fractals.csv) registos"

echo "=== GRAYSCOTT ==="
for size in 32 64 96 128 160 192 224 256 288 320 384 448 512; do
    for iters in 500 1000 2000 3000 4000 5000 6000 7000 8000; do
        for seed in center ring stripe; do
            for ext in false true; do
                curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=0.030&k=0.062&stopOnExtinction=$ext&seedMode=$seed" > /dev/null
            done
        done
    done
done

# Variar F e K também
for size in 128 256 384; do
    for iters in 2000 5000 8000; do
        for f in 0.010 0.020 0.030 0.040 0.050 0.060; do
            for k in 0.050 0.055 0.060 0.062 0.065 0.070; do
                curl -s "http://127.0.0.1:8000/grayscott?size=$size&maxIterations=$iters&f=$f&k=$k&stopOnExtinction=false&seedMode=center" > /dev/null
            done
        done
    done
done
echo "GrayScott done: $(wc -l < metrics_grayscott.csv) registos"

echo "=== DNA ==="
SEQ1_SHORT="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCC"
SEQ2_SHORT="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCC"

SEQ1_MED="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGG"
SEQ2_MED="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGG"

SEQ1_LONG="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGT"
SEQ2_LONG="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGT"

# Sequências curtas — variar minLength e stopOnFirst
for ml in 3 5 8 10 12 15 20 25 30; do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_SHORT&seq2=$SEQ2_SHORT&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

# Sequências médias — variar minLength e stopOnFirst
for ml in 3 5 8 10 12 15 20 25 30 40 50; do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_MED&seq2=$SEQ2_MED&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

# Sequências longas — variar minLength e stopOnFirst
for ml in 3 5 8 10 15 20 25 30 40 50 60 70; do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_LONG&seq2=$SEQ2_LONG&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "DNA done: $(wc -l < metrics_dna.csv) registos"
echo "=== TODOS OS TESTES CONCLUÍDOS ==="
