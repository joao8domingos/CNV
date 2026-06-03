#!/bin/bash

ts=$(date +'%Y%m%d_%H%M%S')

curl -s "http://CNV-LoadBalancer-1551003423.us-east-1.elb.amazonaws.com/fractals?w=4000&h=2000&iterations=1000" | awk -F',' '{print $2}' | tr -d '" \n\r' | base64 -d > "julia_M_${ts}.png"

