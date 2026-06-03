#!/bin/bash
source config.sh

aws dynamodb delete-table --table-name CNV-Metrics-Fractals 2>/dev/null
aws dynamodb delete-table --table-name CNV-Metrics-GrayScott 2>/dev/null
aws dynamodb delete-table --table-name CNV-Metrics-DNA 2>/dev/null

aws dynamodb delete-table --table-name CNV-TrainingBase-Fractals 2>/dev/null
aws dynamodb delete-table --table-name CNV-TrainingBase-GrayScott-NoStop 2>/dev/null
aws dynamodb delete-table --table-name CNV-TrainingBase-GrayScott-Stop 2>/dev/null
aws dynamodb delete-table --table-name CNV-TrainingBase-DNA 2>/dev/null

echo "Terminating Auto Scaling Group..."
aws autoscaling update-auto-scaling-group \
    --auto-scaling-group-name CNV-AutoScalingGroup \
    --min-size 0 \
    --max-size 0 \
    --desired-capacity 0 2>/dev/null

sleep 60

aws autoscaling delete-auto-scaling-group \
    --auto-scaling-group-name CNV-AutoScalingGroup \
    --force-delete 2>/dev/null

echo "Deleting Launch Template..."
aws ec2 delete-launch-template \
    --launch-template-name CNV-LaunchTemplate 2>/dev/null

echo "Deleting Load Balancer..."
aws elb delete-load-balancer \
    --load-balancer-name CNV-LoadBalancer 2>/dev/null

echo "Done. Waiting for resources to be fully deleted..."
sleep 30
echo "All resources deleted."
