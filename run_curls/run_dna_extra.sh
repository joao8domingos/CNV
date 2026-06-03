#!/bin/bash

echo "=== DNA — TESTES ADICIONAIS ==="

# Sequências de tamanhos muito variados
SEQ1_XS="human_HBB:ATGGTGCATCTGACTCCT"
SEQ2_XS="chimpanzee_HBB:ATGGTGCACCTGACTCCT"

SEQ1_S="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCC"
SEQ2_S="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCC"

SEQ1_M="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGG"
SEQ2_M="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGG"

SEQ1_L="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGT"
SEQ2_L="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGT"

SEQ1_XL="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGTGATGGCCTGGCTCACCTGGACAACCTCAAGGGCACCTTTGCCACACTGAGTGAGCTGCACTGTGACAAGCTGCACGTGGATCCTGAGAACTTCAGG"
SEQ2_XL="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGTGATGGCCTGGCTCACCTGGACAACCTCAAGGGCACCTTTGCCACACTGAGTGAGCTGCACTGTGACAAGCTGCACGTGGATCCTGAGAACTTCAGG"

SEQ1_XXL="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGTGATGGCCTGGCTCACCTGGACAACCTCAAGGGCACCTTTGCCACACTGAGTGAGCTGCACTGTGACAAGCTGCACGTGGATCCTGAGAACTTCAGGCTCCTGGGCAACGTGCTGGTCTGTGTGCTGGCCCATCACTTTGGCAAAGAATTCACCCCACCAGTGCAGGCTGCCTATCAGAAAGTGGTGGCTGGTGTGGCTAATGCCCTGGCCCACAAGTATCACTAA"
SEQ2_XXL="chimpanzee_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGTGATGGCCTGGCTCACCTGGACAACCTCAAGGGCACCTTTGCCACACTGAGTGAGCTGCACTGTGACAAGCTGCACGTGGATCCTGAGAACTTCAGGCTCCTGGGCAACGTGCTGGTCTGTGTGCTGGCCCATCACTTTGGCAAAGAATTCACCCCACCAGTGCAGGCTGCCTATCAGAAAGTGGTGGCTGGTGTGGCTAATGCCCTGGCCCACAAGTATCACTAA"

SEQ1_RAT="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGG"
SEQ2_RAT="norway_rat_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGAATGCCATTACTGCCCTGTGGGGAAAGGTGAATGTGGAAGAAGTTGGTGGTGAGGCCCTGGGCAGG"

SEQ1_RAT_L="human_HBB:ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAACGTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGT"
SEQ2_RAT_L="norway_rat_HBB:ATGGTGCACCTGACTCCTGAGGAGAAGAATGCCATTACTGCCCTGTGGGGAAAGGTGAATGTGGAAGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAGAGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAGGTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGT"

# minLength = 1 é um caso extremo importante — testa todos os tamanhos
echo "--- minLength=1 todos os tamanhos ---"
for sof in false true; do
    curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XS&seq2=$SEQ2_XS&minLength=1&stopOnFirst=$sof" > /dev/null
    curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_S&seq2=$SEQ2_S&minLength=1&stopOnFirst=$sof" > /dev/null
    curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_M&seq2=$SEQ2_M&minLength=1&stopOnFirst=$sof" > /dev/null
    curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_L&seq2=$SEQ2_L&minLength=1&stopOnFirst=$sof" > /dev/null
    curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XL&seq2=$SEQ2_XL&minLength=1&stopOnFirst=$sof" > /dev/null
    curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XXL&seq2=$SEQ2_XXL&minLength=1&stopOnFirst=$sof" > /dev/null
done

# minLength muito grande — poucos ou nenhuns matches
echo "--- minLength muito grande ---"
for ml in 50 60 70 80 90 100 110 120 150 200; do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XL&seq2=$SEQ2_XL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XXL&seq2=$SEQ2_XXL&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

# Varredura densa de minLength para cada tamanho
echo "--- Varredura densa XS ---"
for ml in $(seq 1 18); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XS&seq2=$SEQ2_XS&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "--- Varredura densa S ---"
for ml in $(seq 1 33); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_S&seq2=$SEQ2_S&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "--- Varredura densa M ---"
for ml in $(seq 1 90); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_M&seq2=$SEQ2_M&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "--- Varredura densa L ---"
for ml in $(seq 1 5) $(seq 6 10) $(seq 11 20) $(seq 21 50) $(seq 51 100) $(seq 101 220); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_L&seq2=$SEQ2_L&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "--- Varredura densa XL ---"
for ml in $(seq 1 5) $(seq 6 10) $(seq 11 20) $(seq 21 50) $(seq 51 100) $(seq 101 300); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XL&seq2=$SEQ2_XL&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "--- Varredura densa XXL ---"
for ml in $(seq 1 5) $(seq 6 10) $(seq 11 20) $(seq 21 50) $(seq 51 100) $(seq 101 440); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XXL&seq2=$SEQ2_XXL&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

# Norway rat — pouca similaridade
echo "--- Norway rat M ---"
for ml in $(seq 1 90); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_RAT&seq2=$SEQ2_RAT&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

echo "--- Norway rat L ---"
for ml in $(seq 1 5) $(seq 6 20) $(seq 21 50) $(seq 51 220); do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_RAT_L&seq2=$SEQ2_RAT_L&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

# Combinações cruzadas densas
echo "--- Combinações cruzadas ---"
for ml in 1 2 3 5 8 10 15 20 30 50; do
    for sof in false true; do
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XS&seq2=$SEQ2_M&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XS&seq2=$SEQ2_XL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_S&seq2=$SEQ2_L&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_S&seq2=$SEQ2_XXL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_M&seq2=$SEQ2_XL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_M&seq2=$SEQ2_XXL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_L&seq2=$SEQ2_XXL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_RAT&seq2=$SEQ2_M&minLength=$ml&stopOnFirst=$sof" > /dev/null
        curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_RAT&seq2=$SEQ2_XL&minLength=$ml&stopOnFirst=$sof" > /dev/null
    done
done

# Repetições para capturar variabilidade de tempo
echo "--- Repetições ---"
for rep in $(seq 1 5); do
    for ml in 1 5 10 20 50; do
        for sof in false true; do
            curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_M&seq2=$SEQ2_M&minLength=$ml&stopOnFirst=$sof" > /dev/null
            curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_L&seq2=$SEQ2_L&minLength=$ml&stopOnFirst=$sof" > /dev/null
            curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XL&seq2=$SEQ2_XL&minLength=$ml&stopOnFirst=$sof" > /dev/null
            curl -s "http://127.0.0.1:8000/dna?seq1=$SEQ1_XXL&seq2=$SEQ2_XXL&minLength=$ml&stopOnFirst=$sof" > /dev/null
        done
    done
done

echo "DNA done: $(wc -l < metrics_dna.csv) registos"
echo "=== CONCLUÍDO ==="
